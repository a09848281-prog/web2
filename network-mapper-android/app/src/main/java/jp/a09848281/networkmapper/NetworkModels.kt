package jp.a09848281.networkmapper

data class NetworkDevice(
    val ipAddress: String,
    val macAddress: String,
    val displayName: String,
    val deviceType: String,
    val manufacturer: String,
    val model: String,
    val operatingSystem: String,
    val openPorts: List<Int>,
    val services: List<String>,
    val discoveryMethods: List<String>,
    val confidence: String,
    val isGateway: Boolean = false
)

data class ScanResult(
    val localIp: String,
    val subnet: String,
    val prefixLength: Int,
    val gateway: String,
    val scannedAddressCount: Int,
    val truncated: Boolean,
    val devices: List<NetworkDevice>,
    val startedAtMillis: Long,
    val finishedAtMillis: Long
) {
    val durationMillis: Long
        get() = (finishedAtMillis - startedAtMillis).coerceAtLeast(0L)
}

data class ScanProgress(val percent: Int, val message: String)
