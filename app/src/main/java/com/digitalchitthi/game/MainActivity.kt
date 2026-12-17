package com.digitalchitthi.game

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.digitalchitthi.game.model.GamePhase
import com.digitalchitthi.game.network.PlayerClient
import com.digitalchitthi.game.server.ManagerServer
import com.google.gson.Gson
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.net.Inet4Address
import java.net.NetworkInterface

class MainActivity : ComponentActivity() {
    private var managerServer: ManagerServer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    var role by remember { mutableStateOf<String?>(null) }
                    when (role) {
                        null -> HomeScreen(
                            onManager = { role = "MANAGER" },
                            onPlayer = { role = "PLAYER" }
                        )
                        "MANAGER" -> ManagerDashboard {
                            if (managerServer == null) {
                                managerServer = ManagerServer(8080).also { it.start() }
                            }
                            managerServer!!
                        }
                        "PLAYER" -> PlayerDashboard()
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        managerServer?.stop()
        super.onDestroy()
    }
}

@Composable
fun HomeScreen(onManager: () -> Unit, onPlayer: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text("डिजिटल चिठ्ठी गेम", style = MaterialTheme.typography.headlineLarge)
        Spacer(Modifier.height(8.dp))
        Text("१ मॅनेजर + १० खेळाडू (लोकल Wi-Fi)")
        Spacer(Modifier.height(32.dp))
        Button(onClick = onManager, modifier = Modifier.fillMaxWidth().height(56.dp)) {
            Text("मॅनेजर (Manager)")
        }
        Spacer(Modifier.height(16.dp))
        OutlinedButton(onClick = onPlayer, modifier = Modifier.fillMaxWidth().height(56.dp)) {
            Text("खेळाडू (Player)")
        }
    }
}

@Composable
fun ManagerDashboard(getOrCreateServer: () -> ManagerServer) {
    val server = remember { getOrCreateServer() }
    val localIp = remember { getLocalIpAddress() }
    var snapshot by remember { mutableStateOf(server.getManagerSnapshot()) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var showReport by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        while (true) {
            snapshot = server.getManagerSnapshot()
            delay(1000)
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text("मॅनेजर डॅशबोर्ड", style = MaterialTheme.typography.headlineSmall)
        Text("IP: $localIp:8080  |  रूम कोड: ${server.roomCode}")
        Text("जोडलेले खेळाडू: ${snapshot.players.size}/10  |  मॅच पूर्ण: ${snapshot.players.count { it.isMatched }}/10")
        Spacer(Modifier.height(12.dp))

        if (snapshot.phase == GamePhase.READY_TO_DISTRIBUTE) {
            Button(
                onClick = {
                    val res = server.executeFairDistribution()
                    if (res.isFailure) errorMsg = res.exceptionOrNull()?.message
                    snapshot = server.getManagerSnapshot()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("चिठ्ठ्यांचे रँडम वाटप सुरू करा")
            }
        }
        if (snapshot.phase == GamePhase.COMPLETED) {
            Button(onClick = { showReport = !showReport }, modifier = Modifier.fillMaxWidth()) {
                Text(if (showReport) "खेळाडू यादी पहा" else "संपूर्ण फायनल रिपोर्ट पहा")
            }
        }
        errorMsg?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Spacer(Modifier.height(12.dp))

        LazyColumn {
            if (!showReport) {
                items(snapshot.players) { p ->
                    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Row(
                            modifier = Modifier.padding(12.dp).fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("${p.displayName} (${p.colorName})")
                            Text(if (p.isMatched) "✅ मॅच पूर्ण" else "⏳ प्रलंबित")
                        }
                    }
                }
            } else {
                items(snapshot.players) { recipient ->
                    val slips = snapshot.distributions.filter { it.recipientId == recipient.id }
                    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                "${recipient.displayName} - एकूण प्राप्त चिठ्ठ्या: ${slips.size}",
                                style = MaterialTheme.typography.titleMedium
                            )
                            slips.forEach { s ->
                                Text("• ${s.senderId} (${s.senderColorName}) → नंबर: ${s.actualNumber}")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PlayerDashboard() {
    val scope = rememberCoroutineScope()
    val gson = remember { Gson() }

    var ip by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var token by remember { mutableStateOf<String?>(null) }
    var playerId by remember { mutableStateOf("") }
    var colorName by remember { mutableStateOf("") }
    var whiteNum by remember { mutableStateOf(0) }
    var matchInput by remember { mutableStateOf("") }
    var isMatched by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf("") }
    var receivedColors by remember { mutableStateOf(listOf<String>()) }

    LaunchedEffect(token) {
        if (token != null) {
            while (true) {
                val res = PlayerClient.get("http://$ip:8080", "/status?token=$token")
                res.onSuccess { json ->
                    val map = gson.fromJson(json, Map::class.java)
                    val slips = map["receivedSlips"] as? List<*> ?: emptyList<Any>()
                    receivedColors = slips.mapNotNull {
                        val s = it as? Map<*, *>
                        "${s?.get("senderId")} (${s?.get("senderColorName")})"
                    }
                }
                delay(1500)
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text("खेळाडू डॅशबोर्ड", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(12.dp))

        if (token == null) {
            OutlinedTextField(ip, { ip = it }, label = { Text("मॅनेजर IP (उदा. 192.168.1.5)") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(code, { code = it }, label = { Text("रूम कोड") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(name, { name = it }, label = { Text("तुमचे नाव") }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(12.dp))
            Button(
                enabled = ip.isNotBlank() && code.isNotBlank() && name.isNotBlank(),
                onClick = {
                    scope.launch {
                        val cleanIp = ip.trim().removePrefix("http://").removePrefix("https://").trimEnd('/')
                        val res = PlayerClient.get(
                            "http://$cleanIp:8080",
                            "/join?code=${PlayerClient.enc(code.trim())}&name=${PlayerClient.enc(name.trim())}"
                        )
                        res.onSuccess { json ->
                            val map = gson.fromJson(json, Map::class.java)
                            if (map["error"] != null) {
                                statusMsg = map["error"].toString()
                            } else {
                                token = map["token"].toString()
                                playerId = map["id"].toString()
                                colorName = map["colorName"].toString()
                                whiteNum = (map["whiteSlipNumber"] as Double).toInt()
                                statusMsg = "तुम्ही यशस्वीरित्या जोडले गेला आहात!"
                            }
                        }.onFailure { statusMsg = "जोडता आले नाही: ${it.message}" }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("गेममध्ये सामील व्हा")
            }
        } else {
            Text("तुमची ओळख: $playerId  |  रंग: $colorName")
            Text("तुमची गुप्त पांढरी चिठ्ठी: $whiteNum", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(12.dp))

            if (!isMatched) {
                OutlinedTextField(
                    matchInput,
                    { matchInput = it },
                    label = { Text("तुमच्या रंगीत चिठ्ठीतील जुळणारा नंबर टाका") },
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    enabled = matchInput.isNotBlank(),
                    onClick = {
                        scope.launch {
                            val res = PlayerClient.get(
                                "http://${ip.trim().removePrefix("http://").removePrefix("https://").trimEnd('/')}:8080",
                                "/match?token=$token&number=${PlayerClient.enc(matchInput.trim())}"
                            )
                            res.onSuccess { json ->
                                val map = gson.fromJson(json, Map::class.java)
                                if (map["matched"] == true) {
                                    isMatched = true
                                    statusMsg = "मॅचिंग यशस्वी! इतर खेळाडूंची प्रतीक्षा करा."
                                } else {
                                    statusMsg = map["error"]?.toString() ?: "चुकीचा नंबर"
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("मॅचिंग कन्फर्म करा")
                }
            } else {
                Text("✅ तुमचे मॅचिंग पूर्ण झाले आहे.")
                Spacer(Modifier.height(12.dp))
                Text("प्राप्त चिठ्ठ्या (नंबर गुप्त आहेत):")
                receivedColors.forEach { Text("• $it ची चिठ्ठी") }
            }
        }

        if (statusMsg.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(statusMsg)
        }
    }
}

fun getLocalIpAddress(): String {
    val interfaces = NetworkInterface.getNetworkInterfaces()
    while (interfaces.hasMoreElements()) {
        val intf = interfaces.nextElement()
        val addrs = intf.inetAddresses
        while (addrs.hasMoreElements()) {
            val addr = addrs.nextElement()
            if (!addr.isLoopbackAddress && addr is Inet4Address) {
                return addr.hostAddress ?: "127.0.0.1"
            }
        }
    }
    return "127.0.0.1"
}
