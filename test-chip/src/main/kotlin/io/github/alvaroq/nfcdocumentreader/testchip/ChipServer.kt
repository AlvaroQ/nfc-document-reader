package io.github.alvaroq.nfcdocumentreader.testchip

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/**
 * Serves one [SimulatedChip] on a local TCP port, for readers that do not
 * run in this JVM. Both ways: a 4-byte big-endian length, then the APDU.
 * A removed document closes the connection.
 */
public class ChipServer(private val chip: SimulatedChip) : AutoCloseable {
    private val socket = ServerSocket(0, 1, InetAddress.getLoopbackAddress())

    public val port: Int get() = socket.localPort

    private val worker = thread(isDaemon = true, name = "simulated-chip") {
        try {
            socket.accept().use { connection ->
                val input = DataInputStream(connection.getInputStream())
                val output = DataOutputStream(connection.getOutputStream())
                while (true) {
                    val command = ByteArray(input.readInt()).also(input::readFully)
                    val answer = try {
                        chip.transmit(command)
                    } catch (e: ChipRemovedException) {
                        return@thread
                    }
                    output.writeInt(answer.size)
                    output.write(answer)
                    output.flush()
                }
            }
        } catch (e: IOException) {
            // The reader hung up, or the server was closed.
        }
    }

    override fun close() {
        socket.close()
        worker.join(1_000)
    }
}
