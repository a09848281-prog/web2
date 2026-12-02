package jp.a09848281.networkmapper

internal object NetworkMath {
    fun ipv4ToLong(address: String): Long {
        val parts = address.split(".")
        require(parts.size == 4) { "Invalid IPv4 address" }
        var value = 0L
        for (part in parts) {
            val octet = part.toIntOrNull() ?: throw IllegalArgumentException("Invalid IPv4 address")
            require(octet in 0..255) { "Invalid IPv4 address" }
            value = (value shl 8) or octet.toLong()
        }
        return value and 0xFFFF_FFFFL
    }

    fun longToIpv4(value: Long): String {
        val safe = value and 0xFFFF_FFFFL
        return listOf(
            (safe ushr 24) and 0xFF,
            (safe ushr 16) and 0xFF,
            (safe ushr 8) and 0xFF,
            safe and 0xFF
        ).joinToString(".")
    }

    fun hostAddresses(localAddress: String, prefixLength: Int, maxHosts: Int): List<String> {
        require(prefixLength in 1..30) { "Unsupported IPv4 prefix length" }
        require(maxHosts > 0) { "maxHosts must be positive" }
        val address = ipv4ToLong(localAddress)
        val mask = (0xFFFF_FFFFL shl (32 - prefixLength)) and 0xFFFF_FFFFL
        val network = address and mask
        val broadcast = network or (mask xor 0xFFFF_FFFFL)
        if (broadcast - network <= 1L) return emptyList()

        val result = ArrayList<String>()
        var candidate = network + 1L
        val lastHost = broadcast - 1L
        while (candidate <= lastHost && result.size < maxHosts) {
            if (candidate != address) result.add(longToIpv4(candidate))
            candidate++
        }
        return result
    }

    fun subnetCidr(localAddress: String, prefixLength: Int): String {
        require(prefixLength in 1..32)
        val address = ipv4ToLong(localAddress)
        val mask = if (prefixLength == 32) 0xFFFF_FFFFL
        else (0xFFFF_FFFFL shl (32 - prefixLength)) and 0xFFFF_FFFFL
        return "${longToIpv4(address and mask)}/$prefixLength"
    }
}
