package com.verastream.feature.sync

import android.content.Context
import android.net.wifi.WifiManager
import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 局域网设备发现：组播广播 + UDP 探测。
 *
 * 不用 mDNS / NSD：Android 12+ 的 NsdManager 需要「附近设备」权限，
 * 原生组播不需要任何运行时权限，只按需持有 WifiManager 的组播锁。
 *
 * 共享端周期性向组播组广播自身；同步端监听组播收集设备，
 * 手动刷新时再发一次探测包，共享端收到后立即单播回应。
 */
object LanDiscovery {
    const val MAGIC = "VERASTREAM-SYNC"
    const val GROUP = "239.255.100.100"
    const val DISCOVERY_PORT = 19528
    const val HTTP_PORT = 9527
    /** 设备名：VeraStream-1234，方便在多台设备之间辨认。 */
    fun deviceName(): String = "VeraStream-${(1000..9999).random()}"

    /**
     * 本机用于局域网互通的 IPv4。
     * 直接取「第一个私有地址」会拿到蜂窝、VPN、虚拟机网卡（10.16.x.x 之类），
     * 所以优先挑看起来像物理 Wi-Fi/以太网的网卡，挑不到再退回第一个私有地址。
     */
    fun localIp(): String? {
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return null
        var fallback: String? = null
        for (iface in interfaces) {
            if (!iface.isUp || iface.isLoopback) continue
            for (address in iface.inetAddresses) {
                val ipv4 = address as? Inet4Address ?: continue
                if (!ipv4.isSiteLocalAddress) continue
                val ip = ipv4.hostAddress ?: continue
                if (fallback == null) fallback = ip
                if (looksLikePhysicalLan(iface.name)) return ip
            }
        }
        return fallback
    }

    /** 网卡名是否像物理 LAN 网卡，而非蜂窝 / VPN / 虚拟交换机。 */
    private fun looksLikePhysicalLan(name: String): Boolean {
        val n = name.lowercase()
        val excluded = listOf(
            "lo", "loopback",
            "rmnet", "ccmni", "ppp", "tun", "tap",
            "vmnet", "vmware", "vbox", "virtualbox",
            "vethernet", "hyper-v", "hyperv", "docker", "br-",
            "bluetooth", "bt", "pan",
            "zerotier", "tailscale", "wireguard", "openvpn",
        )
        return excluded.none { n.contains(it) }
    }

    /** 作为共享端：周期广播自身，并监听探测包做单播回应。 */
    @Suppress("DEPRECATION")
    fun startAnnouncing(
        context: Context,
        httpPort: Int,
        name: String,
        scope: CoroutineScope,
    ): Announcer? = runCatching {
        val lock = acquireMulticastLock(context)
        val group = InetAddress.getByName(GROUP)
        val socket = MulticastSocket(DISCOVERY_PORT).apply {
            timeToLive = 1
            joinGroup(group)
        }
        Announcer(
            socket = socket,
            payload = "$MAGIC|$httpPort|$name".toByteArray(Charsets.UTF_8),
            group = group,
            scope = scope,
            lock = lock,
        ).also { it.start() }
    }.getOrNull()

    /** 作为同步端：监听组播，发现局域网内正在共享的设备。 */
    @Suppress("DEPRECATION")
    fun startListening(
        context: Context,
        scope: CoroutineScope,
        onDevice: (LanDevice) -> Unit,
    ): Listener? = runCatching {
        val lock = acquireMulticastLock(context)
        val group = InetAddress.getByName(GROUP)
        val socket = MulticastSocket(DISCOVERY_PORT).apply { joinGroup(group) }
        val selfIp = localIp()
        val job = scope.launch(Dispatchers.IO) {
            val buffer = ByteArray(512)
            while (isActive) {
                val packet = DatagramPacket(buffer, buffer.size)
                if (runCatching { socket.receive(packet) }.isFailure) break
                val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
                val parts = text.split('|')
                if (parts.size < 3 || parts[0] != MAGIC) continue
                val port = parts[1].toIntOrNull() ?: continue
                val ip = packet.address?.hostAddress ?: continue
                if (ip == selfIp) continue
                onDevice(LanDevice(ip, port, parts[2]))
            }
        }
        Listener(socket, group, job, lock)
    }.getOrNull()

    private fun acquireMulticastLock(context: Context): WifiManager.MulticastLock? = runCatching {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        wifi?.createMulticastLock("verastream-sync")?.apply {
            setReferenceCounted(false)
            acquire()
        }
    }.getOrNull()
}

/** 共享端的广播句柄。 */
class Announcer internal constructor(
    private val socket: MulticastSocket,
    private val payload: ByteArray,
    private val group: InetAddress,
    private val scope: CoroutineScope,
    private val lock: WifiManager.MulticastLock?,
) {
    private var broadcastJob: Job? = null
    private var probeJob: Job? = null
    private var stopped = false

    fun start() {
        broadcastJob = scope.launch(Dispatchers.IO) {
            while (isActive && !stopped) {
                send(group, LanDiscovery.DISCOVERY_PORT)
                delay(2_000L)
            }
        }
        // 收到探测包就单播回去，对方手动刷新时能秒级看到本机
        probeJob = scope.launch(Dispatchers.IO) {
            val buffer = ByteArray(256)
            while (isActive && !stopped) {
                val packet = DatagramPacket(buffer, buffer.size)
                if (runCatching { socket.receive(packet) }.isFailure) break
                val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
                if (text == "${LanDiscovery.MAGIC}|PROBE") send(packet.address, packet.port)
            }
        }
    }

    private fun send(address: InetAddress, port: Int) {
        runCatching { socket.send(DatagramPacket(payload, payload.size, address, port)) }
    }

    fun stop() {
        stopped = true
        broadcastJob?.cancel()
        probeJob?.cancel()
        runCatching { socket.leaveGroup(group) }
        runCatching { socket.close() }
        lock?.let { held ->
            runCatching { if (held.isHeld) held.release() }
        }
    }
}

/** 同步端的组播监听句柄，支持被动发现与主动探测刷新。 */
class Listener internal constructor(
    private val socket: MulticastSocket,
    private val group: InetAddress,
    private val job: Job,
    private val lock: WifiManager.MulticastLock?,
) {
    /** 主动探测一次，促使共享端立即单播回应（手动刷新用）。 */
    fun probe() {
        val payload = "${LanDiscovery.MAGIC}|PROBE".toByteArray(Charsets.UTF_8)
        runCatching {
            socket.send(DatagramPacket(payload, payload.size, group, LanDiscovery.DISCOVERY_PORT))
        }
    }

    fun stop() {
        job.cancel()
        runCatching { socket.leaveGroup(group) }
        runCatching { socket.close() }
        lock?.let { held ->
            runCatching { if (held.isHeld) held.release() }
        }
    }
}
