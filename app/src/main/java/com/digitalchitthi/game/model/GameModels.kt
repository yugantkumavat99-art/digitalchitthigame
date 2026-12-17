package com.digitalchitthi.game.model

data class PlayerState(
    val id: String,              // A ते J
    val displayName: String,
    val colorName: String,
    val colorHex: Long,
    val whiteSlipNumber: Int,    // १ ते १० (गुप्त - फक्त संबंधित खेळाडू व मॅनेजरला)
    val isMatched: Boolean = false,
    val matchedAt: Long? = null
)

data class DistributedSlip(
    val senderId: String,
    val senderColorName: String,
    val senderColorHex: Long,
    val recipientId: String,
    val actualNumber: Int        // खेळाडूंपासून लपवलेला नंबर (फक्त मॅनेजर रिपोर्टमध्ये)
)

data class PlayerSafeSlipView(
    val senderId: String,
    val senderColorName: String,
    val senderColorHex: Long
)

data class AuditLogEntry(
    val timestamp: Long = System.currentTimeMillis(),
    val actor: String,
    val action: String
)

enum class GamePhase {
    WAITING_FOR_PLAYERS,
    MATCHING_IN_PROGRESS,
    READY_TO_DISTRIBUTE,
    COMPLETED
}
