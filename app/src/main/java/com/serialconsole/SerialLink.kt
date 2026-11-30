package com.serialconsole

import android.hardware.usb.UsbManager
import com.hoho.android.usbserial.driver.UsbSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.util.SerialInputOutputManager
import java.util.concurrent.Executors

/** Paramètres de ligne série. */
data class LineSettings(
    val baud: Int = 9600,
    val dataBits: Int = 8,
    val parity: Int = UsbSerialPort.PARITY_NONE,
    val stopBits: Int = UsbSerialPort.STOPBITS_1,
) {
    val label: String
        get() {
            val p = when (parity) {
                UsbSerialPort.PARITY_EVEN -> "E"; UsbSerialPort.PARITY_ODD -> "O"
                UsbSerialPort.PARITY_MARK -> "M"; UsbSerialPort.PARITY_SPACE -> "S"; else -> "N"
            }
            val s = when (stopBits) { UsbSerialPort.STOPBITS_2 -> "2"; UsbSerialPort.STOPBITS_1_5 -> "1.5"; else -> "1" }
            return "$baud $dataBits$p$s"
        }
}

/** Connexion à un câble console USB-série (FTDI, PL2303, CP210x, CH34x, CDC-ACM). */
class SerialLink(
    private val usb: UsbManager,
    val driver: UsbSerialDriver,
    private val onData: (ByteArray) -> Unit,
    private val onError: (Exception) -> Unit,
) {
    private var port: UsbSerialPort? = null
    private var io: SerialInputOutputManager? = null
    private val writer = Executors.newSingleThreadExecutor()

    val chipName: String
        get() = driver.javaClass.simpleName.removeSuffix("SerialDriver")

    fun open(settings: LineSettings) {
        val conn = usb.openDevice(driver.device) ?: throw IllegalStateException("Permission USB manquante")
        val p = driver.ports[0]
        p.open(conn)
        p.setParameters(settings.baud, settings.dataBits, settings.stopBits, settings.parity)
        // Beaucoup d'équipements ignorent ces lignes, mais certains adaptateurs en ont besoin
        runCatching { p.dtr = true; p.rts = true }
        port = p
        io = SerialInputOutputManager(p, object : SerialInputOutputManager.Listener {
            override fun onNewData(data: ByteArray) = onData(data)
            override fun onRunError(e: Exception) = onError(e)
        }).apply { start() }
    }

    fun apply(settings: LineSettings) {
        port?.setParameters(settings.baud, settings.dataBits, settings.stopBits, settings.parity)
    }

    fun write(data: ByteArray) {
        val p = port ?: return
        writer.execute {
            try { p.write(data, 2000) } catch (e: Exception) { onError(e) }
        }
    }

    /** Signal BREAK (récupération de mot de passe Cisco, ROMMON…). */
    fun sendBreak(durationMs: Long = 500) {
        val p = port ?: return
        writer.execute {
            try {
                p.setBreak(true); Thread.sleep(durationMs); p.setBreak(false)
            } catch (e: Exception) { onError(e) }
        }
    }

    fun close() {
        io?.listener = null
        io?.stop(); io = null
        runCatching { port?.close() }; port = null
        writer.shutdownNow()
    }
}
