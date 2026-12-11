package pro.gravit.launcher.gui.core.service

data class AvroraServerStatus(
    val serverId: String,
    val status: String,
    val playersOnline: Int?,
    val maxPlayers: Int,
    val maintenanceMessage: String?,
)
