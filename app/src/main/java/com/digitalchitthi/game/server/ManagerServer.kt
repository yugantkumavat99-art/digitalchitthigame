package com.digitalchitthi.game.server

import com.digitalchitthi.game.model.*
import com.google.gson.Gson
import fi.iki.elonen.NanoHTTPD
import java.util.Collections
import java.util.UUID
import kotlin.random.Random

class ManagerServer(port: Int = 8080) : NanoHTTPD(port) {
    private val gson = Gson()
    private val lock = Any()

    val roomCode: String = (1000..9999).random().toString()
    var phase: GamePhase = GamePhase.WAITING_FOR_PLAYERS
        private set

    private val playerIds = listOf("A", "B", "C", "D", "E", "F", "G", "H", "I", "J")
    private val palette = listOf(
        "लाल" to 0xFFE53935, "निळा" to 0xFF1E88E5, "हिरवा" to 0xFF43A047,
        "पिवळा" to 0xFFFDD835, "जांभळा" to 0xFF8E24AA, "केशरी" to 0xFFFB8C00,
        "गुलाबी" to 0xFFD81B60, "आकाशी" to 0xFF00ACC1, "तपकिरी" to 0xFF6D4C41,
        "ग्रे" to 0xFF546E7A
    )

    private val players = linkedMapOf<String, PlayerState>()
    private val tokens = mutableMapOf<String, String>() // token -> playerId
    private val shuffledWhiteNumbers = (1..10).shuffled(Random(System.nanoTime())).toMutableList()
    private val allDistributions = mutableListOf<DistributedSlip>()
    val auditLogs = Collections.synchronizedList(mutableListOf<AuditLogEntry>())

    init {
        log("MANAGER", "नवीन गेम तयार झाला. रूम कोड: $roomCode")
    }

    private fun log(actor: String, action: String) {
        auditLogs.add(AuditLogEntry(actor = actor, action = action))
    }

    override fun serve(session: IHTTPSession): Response {
        val uri = session.uri
        val params = session.parameters

        return synchronized(lock) {
            when (uri) {
                "/join" -> handleJoin(params)
                "/status" -> handlePlayerStatus(params)
                "/match" -> handleMatch(params)
                else -> jsonResponse(Response.Status.NOT_FOUND, mapOf("error" to "अवैध विनंती"))
            }
        }
    }

    private fun handleJoin(params: Map<String, List<String>>): Response {
        val code = params["code"]?.firstOrNull()
        val name = params["name"]?.firstOrNull()?.take(20) ?: "खेळाडू"

        if (code != roomCode) {
            return jsonResponse(Response.Status.FORBIDDEN, mapOf("error" to "चुकीचा रूम कोड!"))
        }
        if (name.isBlank()) {
            return jsonResponse(Response.Status.BAD_REQUEST, mapOf("error" to "कृपया तुमचे नाव टाका."))
        }
        if (players.size >= 10) {
            return jsonResponse(Response.Status.FORBIDDEN, mapOf("error" to "सर्व १० खेळाडू जोडले गेले आहेत."))
        }

        val index = players.size
        val id = playerIds[index]
        val (colorName, colorHex) = palette[index]
        val whiteNum = shuffledWhiteNumbers[index]
        val token = UUID.randomUUID().toString()

        players[id] = PlayerState(
            id = id,
            displayName = "$name ($id)",
            colorName = colorName,
            colorHex = colorHex,
            whiteSlipNumber = whiteNum
        )
        tokens[token] = id
        log(id, "$name जोडला गेला (रंग: $colorName). गुप्त पांढरी चिठ्ठी दिली गेली.")

        if (players.size == 10) {
            phase = GamePhase.MATCHING_IN_PROGRESS
            log("SYSTEM", "सर्व १० खेळाडू जोडले गेले. मॅचिंग सुरू झाले.")
        }

        return jsonResponse(
            Response.Status.OK,
            mapOf(
                "token" to token,
                "id" to id,
                "colorName" to colorName,
                "colorHex" to colorHex,
                "whiteSlipNumber" to whiteNum
            )
        )
    }

    private fun handleMatch(params: Map<String, List<String>>): Response {
        val token = params["token"]?.firstOrNull()
        val chosen = params["number"]?.firstOrNull()?.toIntOrNull()
        val playerId = tokens[token] ?: return jsonResponse(Response.Status.UNAUTHORIZED, mapOf("error" to "अवैध टोकन"))
        val player = players[playerId]!!

        if (players.size < 10 || phase != GamePhase.MATCHING_IN_PROGRESS) {
            return jsonResponse(Response.Status.CONFLICT, mapOf("error" to "सर्व १० खेळाडू जोडले गेल्यावरच मॅचिंग सुरू होईल."))
        }
        if (player.isMatched) {
            return jsonResponse(Response.Status.OK, mapOf("matched" to true, "message" to "आधीच मॅच झाले आहे."))
        }
        if (chosen != player.whiteSlipNumber) {
            log(playerId, "चुकीचा मॅच प्रयत्न ($chosen).")
            return jsonResponse(Response.Status.BAD_REQUEST, mapOf("error" to "हा नंबर पांढऱ्या चिठ्ठीशी जुळत नाही!"))
        }

        players[playerId] = player.copy(isMatched = true, matchedAt = System.currentTimeMillis())
        log(playerId, "पांढरी चिठ्ठी अचूक मॅच केली.")

        if (players.size == 10 && players.values.all { it.isMatched }) {
            phase = GamePhase.READY_TO_DISTRIBUTE
            log("SYSTEM", "सर्व १० खेळाडूंचे मॅचिंग पूर्ण! वाटपासाठी तयार.")
        }

        return jsonResponse(Response.Status.OK, mapOf("matched" to true))
    }

    private fun handlePlayerStatus(params: Map<String, List<String>>): Response {
        val token = params["token"]?.firstOrNull()
        val playerId = tokens[token] ?: return jsonResponse(Response.Status.UNAUTHORIZED, mapOf("error" to "अवैध टोकन"))

        val safeReceived = allDistributions
            .filter { it.recipientId == playerId }
            .map { PlayerSafeSlipView(it.senderId, it.senderColorName, it.senderColorHex) }

        return jsonResponse(
            Response.Status.OK,
            mapOf(
                "phase" to phase.name,
                "matchedCount" to players.values.count { it.isMatched },
                "connectedCount" to players.size,
                "receivedSlips" to safeReceived
            )
        )
    }

    fun executeFairDistribution(): Result<Unit> = synchronized(lock) {
        if (phase != GamePhase.READY_TO_DISTRIBUTE) {
            return Result.failure(IllegalStateException("सर्व १० खेळाडूंचे मॅचिंग पूर्ण झाल्याशिवाय वाटप सुरू करता येणार नाही."))
        }
        allDistributions.clear()

        for (sender in players.values) {
            val remainingNumbers = (1..10).filter { it != sender.whiteSlipNumber }.shuffled()
            val recipients = players.values.filter { it.id != sender.id }.shuffled()

            for (i in 0 until 9) {
                allDistributions.add(
                    DistributedSlip(
                        senderId = sender.id,
                        senderColorName = sender.colorName,
                        senderColorHex = sender.colorHex,
                        recipientId = recipients[i].id,
                        actualNumber = remainingNumbers[i]
                    )
                )
            }
        }

        check(allDistributions.size == 90) { "एकूण ९० चिठ्ठ्या असाव्यात!" }
        check(allDistributions.none { it.senderId == it.recipientId }) { "स्वतःची चिठ्ठी स्वतःला दिली गेली!" }

        phase = GamePhase.COMPLETED
        log("MANAGER", "९० रंगीत चिठ्ठ्यांचे रँडम व सुरक्षित वाटप पूर्ण झाले.")
        Result.success(Unit)
    }

    fun getManagerSnapshot(): ManagerSnapshot = synchronized(lock) {
        ManagerSnapshot(
            phase = phase,
            players = players.values.toList(),
            distributions = allDistributions.toList(),
            auditLogs = auditLogs.toList()
        )
    }

    private fun jsonResponse(status: Response.Status, body: Any): Response {
        return newFixedLengthResponse(status, "application/json", gson.toJson(body))
    }
}

data class ManagerSnapshot(
    val phase: GamePhase,
    val players: List<PlayerState>,
    val distributions: List<DistributedSlip>,
    val auditLogs: List<AuditLogEntry>
)
