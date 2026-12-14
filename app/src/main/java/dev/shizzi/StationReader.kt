package dev.shizzi

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructTimeval
import java.io.File
import java.net.InetSocketAddress
import java.net.SocketAddress

/**
 * Shizzi+: asks the kernel's nl80211 for the hotspot's associated stations and
 * their byte counters, from the shell process. Whether the shell may open a
 * generic netlink socket depends on the device's SELinux policy, so every
 * failure is reported as a reason rather than assumed away.
 */
class StationReader {

    @Volatile
    private var familyId: Int? = null

    /** Stations on [interfaceName], or the reason they could not be read. */
    fun read(interfaceName: String): Result<List<Nl80211.Station>> = runCatching {
        val ifindex = File("/sys/class/net/$interfaceName/ifindex").readText().trim().toInt()
        val fd = try {
            Os.socket(OsConstants.AF_NETLINK, OsConstants.SOCK_DGRAM or OsConstants.SOCK_CLOEXEC, NETLINK_GENERIC)
        } catch (failure: ErrnoException) {
            throw StationUnavailable("Android does not let the shell open a Wi-Fi statistics socket (${failure.message})")
        }

        try {
            Os.setsockoptTimeval(
                fd,
                OsConstants.SOL_SOCKET,
                OsConstants.SO_RCVTIMEO,
                StructTimeval.fromMillis(RECEIVE_TIMEOUT_MS),
            )
            val kernel = kernelAddress()
            val family = familyId ?: resolveFamily(fd, kernel).also { familyId = it }
            dump(fd, kernel, family, ifindex)
        } catch (failure: ErrnoException) {
            throw StationUnavailable("reading Wi-Fi statistics failed (${failure.message})")
        } finally {
            runCatching { Os.close(fd) }
        }
    }

    private fun resolveFamily(fd: java.io.FileDescriptor, kernel: SocketAddress): Int {
        send(fd, kernel, Nl80211.buildGetFamily(seq = 1, name = "nl80211"))
        val reply = receive(fd)
        return Nl80211.parseFamilyId(reply)
            ?: throw StationUnavailable("this device's Wi-Fi driver does not expose nl80211 to the shell")
    }

    private fun dump(fd: java.io.FileDescriptor, kernel: SocketAddress, family: Int, ifindex: Int): List<Nl80211.Station> {
        send(fd, kernel, Nl80211.buildDumpStations(family, seq = 2, ifindex = ifindex))

        val stations = mutableListOf<Nl80211.Station>()
        repeat(MAX_DATAGRAMS) {
            val parsed = Nl80211.parseStations(receive(fd))
            parsed.errno?.let { errno -> throw StationUnavailable("the kernel refused the station list (errno $errno)") }
            stations += parsed.stations
            if (parsed.isDone) return stations
        }
        return stations
    }

    private fun send(fd: java.io.FileDescriptor, kernel: SocketAddress, request: ByteArray) {
        Os.sendto(fd, request, 0, request.size, 0, kernel)
    }

    private fun receive(fd: java.io.FileDescriptor): ByteArray {
        val buffer = ByteArray(RECEIVE_BUFFER_BYTES)
        val read = Os.recvfrom(fd, buffer, 0, buffer.size, 0, null as InetSocketAddress?)
        return buffer.copyOf(read)
    }

    /** android.system.NetlinkSocketAddress is not in the public SDK; the shell process has no hidden-API limits. */
    private fun kernelAddress(): SocketAddress =
        Class.forName("android.system.NetlinkSocketAddress")
            .getConstructor(Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            .newInstance(0, 0) as SocketAddress

    class StationUnavailable(message: String) : Exception(message)

    private companion object {
        const val NETLINK_GENERIC = 16
        const val RECEIVE_TIMEOUT_MS = 2_000L
        const val RECEIVE_BUFFER_BYTES = 65_536
        const val MAX_DATAGRAMS = 64
    }
}
