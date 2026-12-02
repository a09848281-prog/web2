package jp.a09848281.networkmapper

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.Socket
import java.net.SocketAddress
import java.net.URL
import java.net.HttpURLConnection
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.CompletionService
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import kotlin.math.min

class NetworkScanner(private val context: Context) {
    companion object {
        private const val MAX_HOSTS = 512
        private const val WORKERS = 24
        private const val CONNECT_TIMEOUT_MS = 120
        private const val MDNS_TIMEOUT_MS = 1600
        private const val SSDP_TIMEOUT_MS = 2000

        // Bounded common-service inventory; this is not a full 65,535-port scan.
        private val PORTS = listOf(
            21, 22, 23, 53, 80, 81, 135, 139, 443, 445,
            515, 554, 631, 8008, 8009, 8080, 8443, 5000, 5001, 9100
        )
        private val PORT_NAMES = mapOf(
            21 to "FTP", 22 to "SSH", 23 to "Telnet", 53 to "DNS",
            80 to "HTTP", 81 to "HTTP-alt", 135 to "MS-RPC",
            139 to "NetBIOS", 443 to "HTTPS", 445 to "SMB",
            515 to "LPD printer", 554 to "RTSP", 631 to "IPP printer",
            8008 to "HTTP / Cast", 8009 to "Cast control",
            8080 to "HTTP-alt", 8443 to "HTTPS-alt",
            5000 to "HTTP / NAS (possible)", 5001 to "HTTPS / NAS (possible)",
            9100 to "JetDirect printer"
        )
    }

    private data class Environment(
        val network: Network,
        val localIp: String,
        val prefix: Int,
        val gateway: String,
        val interfaceName: String
    )

    private data class Discovery(
        val ip: String,
        val names: MutableSet<String> = linkedSetOf(),
        val serviceTypes: MutableSet<String> = linkedSetOf(),
        val methods: MutableSet<String> = linkedSetOf(),
        var server: String = "",
        var location: String = "",
        var friendlyName: String = "",
        var manufacturer: String = "",
        var modelName: String = "",
        var modelNumber: String = ""
    )

    private data class Probe(val ip: String, val reachable: Boolean, val openPorts: List<Int>)

    fun scan(onProgress: (ScanProgress) -> Unit): ScanResult {
        val started = System.currentTimeMillis()
        onProgress(ScanProgress(2, "現在のWi-Fi接続を確認しています"))
        val env = currentWifi()
        val targets = NetworkMath.hostAddresses(env.localIp, env.prefix, MAX_HOSTS)
        require(targets.isNotEmpty()) { "探索できるIPv4ホスト範囲がありません。" }

        val discoveries = linkedMapOf<String, Discovery>()

        onProgress(ScanProgress(8, "mDNSサービスを探索しています"))
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val lock = runCatching {
            wifi?.createMulticastLock("NetworkMapperMdns")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()
        try {
            discoverMdns(env.network, env.interfaceName).forEach { (ip, values) ->
                if (inSubnet(ip, env.localIp, env.prefix)) {
                    val item = discoveries.getOrPut(ip) { Discovery(ip) }
                    item.names.addAll(values.first)
                    item.serviceTypes.addAll(values.second)
                    item.methods.add("mDNS")
                }
            }
        } catch (_: Exception) {
            // Optional discovery; continue with other methods.
        } finally {
            runCatching { if (lock?.isHeld == true) lock.release() }
        }

        onProgress(ScanProgress(14, "UPnP / SSDP機器を探索しています"))
        try {
            discoverSsdp(env.network).forEach { (ip, headers) ->
                if (inSubnet(ip, env.localIp, env.prefix)) {
                    val item = discoveries.getOrPut(ip) { Discovery(ip) }
                    item.methods.add("SSDP / UPnP")
                    item.server = headers["server"].orEmpty()
                    item.location = headers["location"].orEmpty()
                    headers["usn"]?.let { item.names.add(it) }
                    headers["st"]?.let { item.serviceTypes.add(it) }
                }
            }
        } catch (_: Exception) {
            // Optional discovery; continue with TCP probes.
        }

        discoveries.values.forEach { readUpnpDescription(env.network, it) }

        onProgress(ScanProgress(20, "Wi-Fi内の機器と主要TCPポートを確認しています"))
        val pool = Executors.newFixedThreadPool(WORKERS)
        val completion: CompletionService<Probe> = ExecutorCompletionService(pool)
        try {
            targets.forEach { ip ->
                val known = discoveries.containsKey(ip)
                completion.submit(Callable { probeHost(env.network, ip, known) })
            }

            val found = linkedMapOf<String, Probe>()
            targets.indices.forEach { index ->
                val result = runCatching { completion.take().get() }.getOrNull()
                if (result != null &&
                    (result.reachable || result.openPorts.isNotEmpty() || discoveries.containsKey(result.ip))
                ) {
                    found[result.ip] = result
                }
                val percent = 20 + ((index + 1) * 70 / targets.size)
                onProgress(ScanProgress(percent, "端末探索中 " + (index + 1) + "/" + targets.size))
            }

            val arp = readArpTable()
            val devices = found.values.map { result ->
                createDevice(result, discoveries[result.ip], arp[result.ip].orEmpty(), env.gateway)
            }.toMutableList()

            if (env.gateway != "取得不可" && devices.none { it.ipAddress == env.gateway }) {
                devices.add(
                    NetworkDevice(
                        ipAddress = env.gateway,
                        macAddress = arp[env.gateway].orEmpty().ifBlank { "取得できず" },
                        displayName = "デフォルトゲートウェイ",
                        deviceType = "ルーター / ゲートウェイ",
                        manufacturer = "不明",
                        model = "不明",
                        operatingSystem = "不明",
                        openPorts = emptyList(),
                        services = listOf("Android LinkPropertiesのデフォルトルート"),
                        discoveryMethods = listOf("Android LinkProperties"),
                        confidence = "ゲートウェイ情報は取得済み",
                        isGateway = true
                    )
                )
            } else {
                val gatewayIndex = devices.indexOfFirst { it.ipAddress == env.gateway }
                if (gatewayIndex >= 0) {
                    devices[gatewayIndex] = devices[gatewayIndex].copy(
                        isGateway = true,
                        deviceType = "ルーター / ゲートウェイ"
                    )
                }
            }

            devices.sortWith(compareBy<NetworkDevice>({ !it.isGateway }, { ipSortKey(it.ipAddress) }))
            onProgress(ScanProgress(100, "探索が完了しました"))
            return ScanResult(
                localIp = env.localIp,
                subnet = NetworkMath.subnetCidr(env.localIp, env.prefix),
                prefixLength = env.prefix,
                gateway = env.gateway,
                scannedAddressCount = targets.size,
                truncated = ((1L shl (32 - env.prefix)) - 2L) > MAX_HOSTS,
                devices = devices,
                startedAtMillis = started,
                finishedAtMillis = System.currentTimeMillis()
            )
        } finally {
            pool.shutdownNow()
        }
    }

    private fun currentWifi(): Environment {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = manager.activeNetwork
            ?: throw IllegalStateException("ネットワークに接続されていません。")
        val caps = manager.getNetworkCapabilities(network)
            ?: throw IllegalStateException("ネットワーク情報を取得できません。")
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            throw IllegalStateException("現在Wi-Fiに接続されていません。Wi-Fiへ接続してから探索してください。")
        }

        val properties = manager.getLinkProperties(network)
            ?: throw IllegalStateException("Wi-FiのIP設定を取得できません。")
        val link = properties.linkAddresses.firstOrNull {
            it.address is Inet4Address &&
                !it.address.isLoopbackAddress &&
                !it.address.isLinkLocalAddress
        } ?: throw IllegalStateException("Wi-FiのIPv4アドレスを取得できません。IPv6のみのネットワークは未対応です。")

        val ip = link.address.hostAddress
            ?: throw IllegalStateException("ローカルIPアドレスを読み取れません。")
        val prefix = link.prefixLength
        if (prefix !in 1..30) {
            throw IllegalStateException("このIPv4サブネット範囲（/" + prefix + "）は一括探索の対象外です。")
        }
        val gateway = properties.routes.firstOrNull {
            it.isDefaultRoute && it.gateway is Inet4Address
        }?.gateway?.hostAddress ?: "取得不可"

        return Environment(network, ip, prefix, gateway, properties.interfaceName.orEmpty())
    }

    private fun probeHost(network: Network, ip: String, discovered: Boolean): Probe {
        val reachable = runCatching { InetAddress.getByName(ip).isReachable(180) }.getOrDefault(false)
        val ports = ArrayList<Int>()
        PORTS.forEach { port ->
            if (isPortOpen(network, ip, port)) ports.add(port)
        }
        return Probe(ip, reachable || discovered, ports)
    }

    private fun isPortOpen(network: Network, ip: String, port: Int): Boolean {
        return try {
            Socket().use { socket ->
                network.bindSocket(socket)
                socket.connect(InetSocketAddress(ip, port), CONNECT_TIMEOUT_MS)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun discoverSsdp(network: Network): Map<String, Map<String, String>> {
        val found = linkedMapOf<String, Map<String, String>>()
        val socket = DatagramSocket(null as SocketAddress?)
        socket.reuseAddress = true
        socket.bind(InetSocketAddress(0))
        socket.soTimeout = 180
        try {
            network.bindSocket(socket)
            listOf(
                "ssdp:all",
                "upnp:rootdevice",
                "urn:schemas-upnp-org:device:MediaRenderer:1"
            ).forEach { target ->
                val body = (
                    "M-SEARCH * HTTP/1.1\r\n" +
                        "HOST: 239.255.255.250:1900\r\n" +
                        "MAN: \"ssdp:discover\"\r\n" +
                        "MX: 1\r\n" +
                        "ST: " + target + "\r\n\r\n"
                    ).toByteArray(StandardCharsets.US_ASCII)
                socket.send(
                    DatagramPacket(
                        body,
                        body.size,
                        InetAddress.getByName("239.255.255.250"),
                        1900
                    )
                )
            }

            val deadline = System.currentTimeMillis() + SSDP_TIMEOUT_MS
            while (System.currentTimeMillis() < deadline) {
                val bytes = ByteArray(8192)
                val packet = DatagramPacket(bytes, bytes.size)
                try {
                    socket.receive(packet)
                    val ip = packet.address.hostAddress ?: continue
                    val text = String(
                        packet.data,
                        packet.offset,
                        packet.length,
                        StandardCharsets.ISO_8859_1
                    )
                    val headers = parseHeaders(text)
                    val merged = found[ip].orEmpty().toMutableMap()
                    headers.forEach { (key, value) -> if (value.isNotBlank()) merged[key] = value }
                    found[ip] = merged
                } catch (_: java.net.SocketTimeoutException) {
                    // Continue until the bounded discovery window expires.
                }
            }
        } finally {
            socket.close()
        }
        return found
    }

    private fun discoverMdns(
        network: Network,
        interfaceName: String
    ): Map<String, Pair<Set<String>, Set<String>>> {
        val wifiInterface = runCatching {
            if (interfaceName.isBlank()) null else NetworkInterface.getByName(interfaceName)
        }.getOrNull()
        val queryNames = listOf(
            "_services._dns-sd._udp.local",
            "_googlecast._tcp.local",
            "_airplay._tcp.local",
            "_ipp._tcp.local",
            "_printer._tcp.local",
            "_workstation._tcp.local"
        )
        val names = linkedMapOf<String, MutableSet<String>>()
        val services = linkedMapOf<String, MutableSet<String>>()
        val group = InetAddress.getByName("224.0.0.251")
        val socket = MulticastSocket(null as SocketAddress?)
        socket.reuseAddress = true
        socket.bind(InetSocketAddress(5353))
        socket.soTimeout = 160
        try {
            network.bindSocket(socket)
            if (wifiInterface != null) {
                socket.joinGroup(InetSocketAddress(group, 5353), wifiInterface)
            } else {
                socket.joinGroup(group)
            }
            queryNames.forEach { name ->
                val query = makeDnsQuery(name)
                socket.send(DatagramPacket(query, query.size, group, 5353))
            }

            val deadline = System.currentTimeMillis() + MDNS_TIMEOUT_MS
            while (System.currentTimeMillis() < deadline) {
                val bytes = ByteArray(9000)
                val packet = DatagramPacket(bytes, bytes.size)
                try {
                    socket.receive(packet)
                    val ip = packet.address.hostAddress ?: continue
                    val parsed = parseDnsResponse(
                        packet.data.copyOfRange(packet.offset, packet.offset + packet.length)
                    )
                    names.getOrPut(ip) { linkedSetOf() }.addAll(parsed.first)
                    services.getOrPut(ip) { linkedSetOf() }.addAll(parsed.second)
                } catch (_: java.net.SocketTimeoutException) {
                    // Continue until the bounded discovery window expires.
                }
            }
        } finally {
            runCatching {
                if (wifiInterface != null) {
                    socket.leaveGroup(InetSocketAddress(group, 5353), wifiInterface)
                } else {
                    socket.leaveGroup(group)
                }
            }
            socket.close()
        }
        return (names.keys + services.keys).associateWith { ip ->
            names[ip].orEmpty().toSet() to services[ip].orEmpty().toSet()
        }
    }

    private fun makeDnsQuery(name: String): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write(byteArrayOf(0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0))
        name.split(".").forEach { label ->
            val part = label.toByteArray(StandardCharsets.US_ASCII)
            out.write(part.size)
            out.write(part)
        }
        out.write(0)
        out.write(byteArrayOf(0, 12, 0, 1)) // PTR / IN
        return out.toByteArray()
    }

    private fun parseDnsResponse(data: ByteArray): Pair<Set<String>, Set<String>> {
        if (data.size < 12) return emptySet<String>() to emptySet()
        val questionCount = readU16(data, 4)
        val recordCount = readU16(data, 6) + readU16(data, 8) + readU16(data, 10)
        var offset = 12
        repeat(questionCount) {
            val (_, next) = readDnsName(data, offset)
            offset = min(data.size, next + 4)
        }

        val names = linkedSetOf<String>()
        val services = linkedSetOf<String>()
        repeat(recordCount) {
            if (offset >= data.size) return@repeat
            val (recordName, next) = readDnsName(data, offset)
            if (next + 10 > data.size) return@repeat
            val type = readU16(data, next)
            val length = readU16(data, next + 8)
            val dataStart = next + 10
            if (dataStart + length > data.size) return@repeat

            if (recordName.isNotBlank()) {
                names.add(recordName)
                if (recordName.startsWith("_")) services.add(recordName)
            }
            when (type) {
                12 -> {
                    val (target, _) = readDnsName(data, dataStart)
                    if (target.isNotBlank()) {
                        names.add(target)
                        if (target.contains("._tcp.") || target.contains("._udp.")) services.add(target)
                    }
                }
                33 -> {
                    if (length >= 7) {
                        val (target, _) = readDnsName(data, dataStart + 6)
                        if (target.isNotBlank()) names.add(target)
                    }
                }
                16 -> {
                    var cursor = dataStart
                    val end = dataStart + length
                    while (cursor < end) {
                        val size = data[cursor].toInt() and 0xFF
                        cursor++
                        if (cursor + size > end) break
                        if (size > 0) names.add(String(data, cursor, size, StandardCharsets.UTF_8))
                        cursor += size
                    }
                }
            }
            offset = dataStart + length
        }
        return names to services
    }

    private fun readDnsName(data: ByteArray, start: Int): Pair<String, Int> {
        val labels = ArrayList<String>()
        var cursor = start
        var nextOffset = -1
        var jumps = 0
        while (cursor in data.indices && jumps < 24) {
            val size = data[cursor].toInt() and 0xFF
            if (size == 0) {
                if (nextOffset < 0) nextOffset = cursor + 1
                break
            }
            if ((size and 0xC0) == 0xC0) {
                if (cursor + 1 >= data.size) break
                val pointer = ((size and 0x3F) shl 8) or (data[cursor + 1].toInt() and 0xFF)
                if (nextOffset < 0) nextOffset = cursor + 2
                cursor = pointer
                jumps++
            } else {
                cursor++
                if (cursor + size > data.size) break
                labels.add(String(data, cursor, size, StandardCharsets.UTF_8))
                cursor += size
            }
        }
        return labels.joinToString(".") to if (nextOffset >= 0) nextOffset else cursor
    }

    private fun readU16(data: ByteArray, offset: Int): Int {
        if (offset + 1 >= data.size) return 0
        return ((data[offset].toInt() and 0xFF) shl 8) or
            (data[offset + 1].toInt() and 0xFF)
    }

    private fun parseHeaders(message: String): Map<String, String> {
        val headers = linkedMapOf<String, String>()
        message.lineSequence().drop(1).forEach { line ->
            val colon = line.indexOf(':')
            if (colon > 0) {
                headers[line.substring(0, colon).trim().lowercase(Locale.US)] =
                    line.substring(colon + 1).trim()
            }
        }
        return headers
    }

    private fun readUpnpDescription(network: Network, item: Discovery) {
        val location = item.location
        if (location.isBlank()) return
        val url = runCatching { URL(location) }.getOrNull() ?: return
        // Accept only an HTTP description hosted by the exact SSDP response IP.
        if (!url.protocol.equals("http", true) || url.host != item.ip) return
        val connection = runCatching {
            network.openConnection(url) as? HttpURLConnection
        }.getOrNull() ?: return

        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 700
            connection.readTimeout = 700
            connection.setRequestProperty("Connection", "close")
            val out = java.io.ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(2048)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count <= 0) break
                    total += count
                    if (total > 48_000) break
                    out.write(buffer, 0, count)
                }
            }
            val xml = String(out.toByteArray(), StandardCharsets.UTF_8)
            item.friendlyName = xmlTag(xml, "friendlyName")
            item.manufacturer = xmlTag(xml, "manufacturer")
            item.modelName = xmlTag(xml, "modelName")
            item.modelNumber = xmlTag(xml, "modelNumber")
        } catch (_: Exception) {
            // Some devices do not publish a UPnP description document.
        } finally {
            connection.disconnect()
        }
    }

    private fun xmlTag(xml: String, tag: String): String {
        val regex = Regex(
            "<" + tag + "(?:\\s[^>]*)?>(.*?)</" + tag + ">",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        return regex.find(xml)?.groupValues?.getOrNull(1).orEmpty()
            .replace("<![CDATA[", "")
            .replace("]]>", "")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .trim()
            .take(120)
    }

    private fun createDevice(
        probe: Probe,
        discovery: Discovery?,
        mac: String,
        gateway: String
    ): NetworkDevice {
        val names = discovery?.names.orEmpty()
        val serviceTypes = discovery?.serviceTypes.orEmpty()
        val portServices = probe.openPorts.mapNotNull { PORT_NAMES[it] }
        val tokens = (
            names + serviceTypes + portServices + listOf(
                discovery?.server.orEmpty(),
                discovery?.friendlyName.orEmpty(),
                discovery?.manufacturer.orEmpty(),
                discovery?.modelName.orEmpty()
            )
            ).joinToString(" ").lowercase(Locale.US)

        val manufacturer = detectManufacturer(
            discovery?.manufacturer.orEmpty(),
            discovery?.server.orEmpty(),
            names.joinToString(" ")
        )
        val model = listOf(discovery?.modelName.orEmpty(), discovery?.modelNumber.orEmpty())
            .firstOrNull { it.isNotBlank() } ?: "取得できず"
        val name = discovery?.friendlyName?.takeIf { it.isNotBlank() }
            ?: names.firstOrNull {
                it.endsWith(".local", true) || (!it.startsWith("_") && !it.contains('.'))
            }?.removeSuffix(".local")
            ?: "機器名不明"

        val type = when {
            probe.ip == gateway -> "ルーター / ゲートウェイ"
            listOf("_ipp.", "_printer.", "printer", "jetdirect").any { tokens.contains(it) } ||
                probe.openPorts.any { it == 515 || it == 631 || it == 9100 } -> "プリンター"
            tokens.contains("googlecast") || tokens.contains("airplay") ||
                tokens.contains("mediarenderer") -> "テレビ / メディア機器"
            tokens.contains("camera") || tokens.contains("onvif") ||
                probe.openPorts.contains(554) -> "カメラ / RTSP機器（推定）"
            probe.openPorts.any { it == 445 || it == 5000 || it == 5001 } -> "PC / NAS（推定）"
            probe.openPorts.contains(22) -> "PC / サーバー（推定）"
            else -> "ネットワーク機器（種類不明）"
        }

        val os = when {
            tokens.contains("windows") -> "Windows（応答情報から推定）"
            tokens.contains("macos") || tokens.contains("mac os") -> "macOS（応答情報から推定）"
            tokens.contains("android") -> "Android（応答情報から推定）"
            probe.openPorts.contains(445) -> "Windows / Samba系の可能性"
            serviceTypes.any { it.contains("_workstation._tcp") } -> "macOS / Linux系の可能性"
            else -> "判定不可"
        }

        val methods = discovery?.methods.orEmpty().toMutableSet()
        if (probe.openPorts.isNotEmpty()) methods.add("TCP接続確認")
        if (probe.reachable && probe.openPorts.isEmpty()) methods.add("ホスト応答")
        if (mac.isNotBlank()) methods.add("ARPテーブル（読み取り可能な場合）")

        val services = (
            portServices +
                serviceTypes.map { "mDNS: " + it } +
                if (discovery?.server?.isNotBlank() == true) {
                    listOf("SSDP: " + discovery.server)
                } else {
                    emptyList()
                }
            ).distinct()

        val confidence = when {
            discovery?.modelName?.isNotBlank() == true && discovery.manufacturer.isNotBlank() ->
                "高（UPnP機器説明にメーカー・モデルあり）"
            discovery != null && (discovery.names.isNotEmpty() || discovery.serviceTypes.isNotEmpty()) ->
                "中（mDNS / UPnP情報から推定）"
            probe.openPorts.isNotEmpty() -> "低〜中（応答ポートから推定）"
            else -> "低（応答のみ）"
        }

        return NetworkDevice(
            ipAddress = probe.ip,
            macAddress = mac.ifBlank { "取得できず" },
            displayName = name,
            deviceType = type,
            manufacturer = manufacturer,
            model = model,
            operatingSystem = os,
            openPorts = probe.openPorts,
            services = services,
            discoveryMethods = methods.toList(),
            confidence = confidence
        )
    }

    private fun detectManufacturer(description: String, server: String, names: String): String {
        if (description.isNotBlank()) return description
        val source = (" " + server + " " + names + " ").lowercase(Locale.US)
        val brands = listOf(
            "samsung" to "Samsung", "apple" to "Apple", "google" to "Google",
            "amazon" to "Amazon", "sony" to "Sony", "lg electronics" to "LG",
            "epson" to "Epson", "canon" to "Canon", "hewlett" to "HP",
            " hp " to "HP", "brother" to "Brother", "synology" to "Synology",
            "qnap" to "QNAP", "xiaomi" to "Xiaomi", "huawei" to "Huawei",
            "tp-link" to "TP-Link", "ubiquiti" to "Ubiquiti", "netgear" to "NETGEAR",
            "asus" to "ASUS", "d-link" to "D-Link", "cisco" to "Cisco",
            "microsoft" to "Microsoft", "nintendo" to "Nintendo"
        )
        return brands.firstOrNull { source.contains(it.first) }?.second ?: "不明"
    }

    private fun readArpTable(): Map<String, String> = runCatching {
        val file = File("/proc/net/arp")
        if (!file.canRead()) return@runCatching emptyMap()
        file.readLines().drop(1).mapNotNull { line ->
            val parts = line.trim().split(Regex("\\s+"))
            if (
                parts.size >= 4 &&
                parts[3].matches(Regex("(?i)([0-9a-f]{2}:){5}[0-9a-f]{2}"))
            ) {
                parts[0] to parts[3].uppercase(Locale.US)
            } else {
                null
            }
        }.toMap()
    }.getOrDefault(emptyMap())

    private fun inSubnet(ip: String, localIp: String, prefix: Int): Boolean = runCatching {
        val mask = (0xFFFF_FFFFL shl (32 - prefix)) and 0xFFFF_FFFFL
        (NetworkMath.ipv4ToLong(ip) and mask) == (NetworkMath.ipv4ToLong(localIp) and mask)
    }.getOrDefault(false)

    private fun ipSortKey(ip: String): Long =
        runCatching { NetworkMath.ipv4ToLong(ip) }.getOrDefault(Long.MAX_VALUE)
}
