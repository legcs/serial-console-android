package com.serialconsole

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.hoho.android.usbserial.driver.UsbSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var usb: UsbManager
    private lateinit var term: TerminalView
    private lateinit var session: TerminalSession
    private lateinit var statusText: TextView
    private lateinit var ctrlBtn: Button
    private lateinit var altBtn: Button
    private lateinit var logBtn: Button

    private var link: SerialLink? = null
    private var settings = LineSettings()
    private var fontSize = 0
    private var ctrlSticky = false
    private var altSticky = false
    private var log: FileOutputStream? = null
    private var logFile: File? = null

    private val prefs by lazy { getSharedPreferences("console", MODE_PRIVATE) }

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val dev = i.usbDevice() ?: return
            when (i.action) {
                ACTION_PERMISSION ->
                    if (i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) connect(dev)
                    else toast("Permission USB refusée")
                UsbManager.ACTION_USB_DEVICE_DETACHED ->
                    if (link?.driver?.device?.deviceName == dev.deviceName) disconnect("Câble débranché")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        usb = getSystemService(USB_SERVICE) as UsbManager
        settings = LineSettings(
            baud = prefs.getInt("baud", 9600),
            dataBits = prefs.getInt("dataBits", 8),
            parity = prefs.getInt("parity", UsbSerialPort.PARITY_NONE),
            stopBits = prefs.getInt("stopBits", UsbSerialPort.STOPBITS_1),
        )
        fontSize = prefs.getInt("fontSize", dp(13f))

        session = TerminalSession(5000, sessionClient)
        session.localEcho = prefs.getBoolean("localEcho", false)

        term = TerminalView(this, null).apply {
            setTerminalViewClient(viewClient)
            setTextSize(fontSize)
            setTypeface(Typeface.MONOSPACE)
            isFocusable = true
            isFocusableInTouchMode = true
            setBackgroundColor(Color.BLACK)
            attachSession(session)
            keepScreenOn = true
        }

        statusText = TextView(this).apply {
            setTextColor(Color.LTGRAY); setPadding(dp(8f), 0, dp(8f), 0); textSize = 13f
        }
        logBtn = btn("Log") { toggleLog() }

        val topBar = row(
            btn("Connecter") { findAndConnect() },
            btn("Vitesse") { showSettings() },
            btn("Break") { link?.sendBreak(); toast("BREAK envoyé") },
            logBtn,
            btn("Effacer") { session.reset(); term.onScreenUpdated() },
            btn("Coller") { pasteClipboard() },
            btn("Écho") { toggleEcho() },
            statusText,
        )

        ctrlBtn = btn("Ctrl") { ctrlSticky = !ctrlSticky; refreshModifiers() }
        altBtn = btn("Alt") { altSticky = !altSticky; refreshModifiers() }
        val keys = row(
            btn("Échap") { send("\u001b") },
            btn("Tab") { send("\t") },
            ctrlBtn, altBtn,
            btn("↑") { arrow('A') }, btn("↓") { arrow('B') },
            btn("←") { arrow('D') }, btn("→") { arrow('C') },
            btn("^C") { send("\u0003") }, btn("^Z") { send("\u001a") },
            btn("?") { send("?") }, btn("|") { send("|") }, btn("/") { send("/") },
            btn("-") { send("-") }, btn("~") { send("~") },
            btn("⌨") { showKeyboard() },
        )

        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            addView(scroll(topBar), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(term, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(scroll(keys), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        })

        val filter = IntentFilter(ACTION_PERMISSION).apply { addAction(UsbManager.ACTION_USB_DEVICE_DETACHED) }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(usbReceiver, filter, RECEIVER_NOT_EXPORTED)
        else registerReceiver(usbReceiver, filter)

        updateStatus()
        session.appendLocal("\u001b[36mConsole série — branchez un câble console USB (FTDI, PL2303, CP210x, CH340, CDC).\u001b[0m\r\n")
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onDestroy() {
        unregisterReceiver(usbReceiver)
        link?.close()
        stopLog()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- connexion

    private fun handleIntent(i: Intent?) {
        val dev = i?.usbDevice()
        if (dev != null) requestAndConnect(dev) else if (link == null) findAndConnect(quiet = true)
    }

    private fun findAndConnect(quiet: Boolean = false) {
        if (link != null) { disconnect("Déconnecté"); return }
        val drivers = UsbSerialProber.getDefaultProber().findAllDrivers(usb)
        when {
            drivers.isEmpty() -> if (!quiet) toast("Aucun câble série détecté")
            drivers.size == 1 -> requestAndConnect(drivers[0].device)
            else -> AlertDialog.Builder(this)
                .setTitle("Choisir le câble")
                .setItems(drivers.map { describe(it) }.toTypedArray()) { _, w -> requestAndConnect(drivers[w].device) }
                .show()
        }
    }

    private fun requestAndConnect(dev: UsbDevice) {
        if (usb.hasPermission(dev)) connect(dev)
        else usb.requestPermission(
            dev, PendingIntent.getBroadcast(
                this, 0, Intent(ACTION_PERMISSION).setPackage(packageName), PendingIntent.FLAG_MUTABLE
            )
        )
    }

    private fun connect(dev: UsbDevice) {
        if (link != null) return
        val driver = UsbSerialProber.getDefaultProber().probeDevice(dev)
        if (driver == null) { toast("Puce non supportée : %04x:%04x".format(dev.vendorId, dev.productId)); return }
        val l = SerialLink(
            usb, driver,
            onData = { data -> session.feed(data, data.size); writeLog(data) },
            onError = { e -> runOnUiThread { disconnect("Erreur : ${e.message}") } },
        )
        try {
            l.open(settings)
        } catch (e: Exception) {
            l.close(); toast("Ouverture impossible : ${e.message}"); return
        }
        link = l
        session.setSink { data, off, count ->
            val bytes = data.copyOfRange(off, off + count)
            link?.write(bytes)
        }
        session.appendLocal("\r\n\u001b[32m[Connecté : ${describe(driver)} — ${settings.label}]\u001b[0m\r\n")
        updateStatus()
        // Réveiller la console : beaucoup d'équipements n'affichent rien avant un retour chariot
        l.write(byteArrayOf('\r'.code.toByte()))
        term.requestFocus()
    }

    private fun disconnect(reason: String) {
        val l = link ?: return
        link = null
        session.setSink(null)
        l.close()
        session.appendLocal("\r\n\u001b[33m[$reason]\u001b[0m\r\n")
        updateStatus()
    }

    private fun describe(d: UsbSerialDriver) =
        "${d.javaClass.simpleName.removeSuffix("SerialDriver")} %04x:%04x".format(d.device.vendorId, d.device.productId)

    // ---------------------------------------------------------------- réglages

    private fun showSettings() {
        val presets = listOf(
            "9600 8N1 — Fortinet, Cisco, HP/Aruba, Juniper" to LineSettings(9600),
            "115200 8N1 — Ubiquiti, MikroTik, Linux, Palo Alto récents" to LineSettings(115200),
            "38400 8N1" to LineSettings(38400),
            "57600 8N1" to LineSettings(57600),
            "19200 8N1" to LineSettings(19200),
            "2400 8N1" to LineSettings(2400),
            "4800 8N1" to LineSettings(4800),
            "230400 8N1" to LineSettings(230400),
            "460800 8N1" to LineSettings(460800),
            "921600 8N1" to LineSettings(921600),
            "9600 7E1" to LineSettings(9600, 7, UsbSerialPort.PARITY_EVEN),
        )
        AlertDialog.Builder(this)
            .setTitle("Paramètres de ligne (actuel : ${settings.label})")
            .setItems(presets.map { it.first }.toTypedArray()) { _, w -> applySettings(presets[w].second) }
            .show()
    }

    private fun applySettings(s: LineSettings) {
        settings = s
        prefs.edit().putInt("baud", s.baud).putInt("dataBits", s.dataBits)
            .putInt("parity", s.parity).putInt("stopBits", s.stopBits).apply()
        try { link?.apply(s) } catch (e: Exception) { toast("Erreur : ${e.message}") }
        session.appendLocal("\r\n\u001b[36m[Ligne : ${s.label}]\u001b[0m\r\n")
        updateStatus()
    }

    private fun toggleEcho() {
        session.localEcho = !session.localEcho
        prefs.edit().putBoolean("localEcho", session.localEcho).apply()
        toast(if (session.localEcho) "Écho local activé" else "Écho local désactivé")
        updateStatus()
    }

    private fun updateStatus() {
        val l = link
        statusText.text = buildString {
            append(if (l != null) "● ${l.chipName}" else "○ déconnecté")
            append("  ${settings.label}")
            if (session.localEcho) append("  écho")
            if (log != null) append("  REC")
        }
        statusText.setTextColor(if (l != null) 0xFF7CFC7C.toInt() else Color.LTGRAY)
    }

    // ---------------------------------------------------------------- journal

    private fun toggleLog() = if (log == null) startLog() else stopLog(announce = true)

    private fun startLog() {
        val dir = File(getExternalFilesDir(null), "logs").apply { mkdirs() }
        val f = File(dir, "console-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".log")
        log = FileOutputStream(f)
        logFile = f
        logBtn.setTextColor(Color.RED)
        toast("Enregistrement : ${f.absolutePath}")
        updateStatus()
    }

    private fun stopLog(announce: Boolean = false) {
        runCatching { log?.close() }
        log = null
        if (::logBtn.isInitialized) logBtn.setTextColor(Color.WHITE)
        val f = logFile
        if (announce && f != null) {
            AlertDialog.Builder(this)
                .setTitle("Journal enregistré")
                .setMessage(f.absolutePath)
                .setPositiveButton("Partager") { _, _ -> shareLog(f) }
                .setNegativeButton("OK", null)
                .show()
        }
        if (::statusText.isInitialized) updateStatus()
    }

    @Synchronized
    private fun writeLog(data: ByteArray) {
        runCatching { log?.write(data) }
    }

    private fun shareLog(f: File) {
        val text = runCatching { f.readText() }.getOrDefault("")
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, f.name)
            putExtra(Intent.EXTRA_TEXT, text.takeLast(500_000))
        }
        startActivity(Intent.createChooser(send, "Partager le journal"))
    }

    // ---------------------------------------------------------------- saisie

    private fun send(s: String) {
        if (altSticky) { altSticky = false; refreshModifiers(); session.write("\u001b") }
        session.write(s)
        term.requestFocus()
    }

    private fun arrow(c: Char) {
        val appMode = session.emulator?.isCursorKeysApplicationMode == true
        send(if (appMode) "\u001bO$c" else "\u001b[$c")
    }

    private fun pasteClipboard() {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        val text = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString() ?: return
        // Fins de ligne -> CR, comme une frappe Entrée
        val norm = text.replace("\r\n", "\r").replace('\n', '\r')
        // Envoi ligne par ligne avec une petite pause : évite de saturer les consoles lentes
        Thread {
            for (line in norm.split('\r').withIndex()) {
                val chunk = line.value + if (line.index < norm.count { it == '\r' }) "\r" else ""
                if (chunk.isNotEmpty()) session.write(chunk.toByteArray())
                Thread.sleep(40)
            }
        }.start()
    }

    private fun showKeyboard() {
        term.requestFocus()
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(term, 0)
    }

    private fun refreshModifiers() {
        ctrlBtn.setTextColor(if (ctrlSticky) Color.CYAN else Color.WHITE)
        altBtn.setTextColor(if (altSticky) Color.CYAN else Color.WHITE)
    }

    private fun TerminalSession.write(s: String) = write(s.toByteArray())
    private fun TerminalSession.write(b: ByteArray) = write(b, 0, b.size)

    // ---------------------------------------------------------------- clients Termux

    private val sessionClient = object : TerminalSessionClient {
        override fun onTextChanged(changedSession: TerminalSession) = term.onScreenUpdated()
        override fun onTitleChanged(changedSession: TerminalSession) {}
        override fun onSessionFinished(finishedSession: TerminalSession) {}
        override fun onCopyTextToClipboard(session: TerminalSession, text: String?) {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("console", text ?: ""))
            toast("Copié")
        }
        override fun onPasteTextFromClipboard(session: TerminalSession?) = pasteClipboard()
        override fun onBell(session: TerminalSession) {}
        override fun onColorsChanged(session: TerminalSession) {}
        override fun onTerminalCursorStateChange(state: Boolean) {}
        override fun setTerminalShellPid(session: TerminalSession, pid: Int) {}
        override fun getTerminalCursorStyle(): Int = 0
        override fun logError(tag: String?, message: String?) {}
        override fun logWarn(tag: String?, message: String?) {}
        override fun logInfo(tag: String?, message: String?) {}
        override fun logDebug(tag: String?, message: String?) {}
        override fun logVerbose(tag: String?, message: String?) {}
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
        override fun logStackTrace(tag: String?, e: Exception?) {}
    }

    private val viewClient = object : TerminalViewClient {
        override fun onScale(scale: Float): Float {
            if (scale < 0.9f || scale > 1.1f) {
                fontSize = (fontSize * (if (scale > 1f) 1.1f else 0.9f)).toInt().coerceIn(dp(7f), dp(32f))
                term.setTextSize(fontSize)
                prefs.edit().putInt("fontSize", fontSize).apply()
                return 1f
            }
            return scale
        }
        override fun onSingleTapUp(e: MotionEvent?) = showKeyboard()
        override fun shouldBackButtonBeMappedToEscape() = false
        override fun shouldEnforceCharBasedInput() = true
        override fun shouldUseCtrlSpaceWorkaround() = false
        override fun isTerminalViewSelected() = true
        override fun copyModeChanged(copyMode: Boolean) {}
        override fun onKeyDown(keyCode: Int, e: KeyEvent?, session: TerminalSession?) = false
        override fun onKeyUp(keyCode: Int, e: KeyEvent?) = false
        override fun onLongPress(event: MotionEvent?) = false
        override fun readControlKey(): Boolean {
            val v = ctrlSticky
            if (v) { ctrlSticky = false; runOnUiThread { refreshModifiers() } }
            return v
        }
        override fun readAltKey(): Boolean {
            val v = altSticky
            if (v) { altSticky = false; runOnUiThread { refreshModifiers() } }
            return v
        }
        override fun readShiftKey() = false
        override fun readFnKey() = false
        override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession?) = false
        override fun onEmulatorSet() {}
        override fun logError(tag: String?, message: String?) {}
        override fun logWarn(tag: String?, message: String?) {}
        override fun logInfo(tag: String?, message: String?) {}
        override fun logDebug(tag: String?, message: String?) {}
        override fun logVerbose(tag: String?, message: String?) {}
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
        override fun logStackTrace(tag: String?, e: Exception?) {}
    }

    // ---------------------------------------------------------------- utils UI

    private fun btn(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        isFocusable = false
        minWidth = 0; minimumWidth = dp(44f)
        setPadding(dp(10f), 0, dp(10f), 0)
        setTextColor(Color.WHITE)
        setOnClickListener { onClick() }
    }

    private fun row(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        views.forEach { addView(it) }
    }

    private fun scroll(v: View) = HorizontalScrollView(this).apply {
        setBackgroundColor(0xFF202020.toInt())
        isHorizontalScrollBarEnabled = false
        addView(v)
    }

    private fun dp(v: Float) =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    @Suppress("DEPRECATION")
    private fun Intent.usbDevice(): UsbDevice? =
        if (Build.VERSION.SDK_INT >= 33) getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        else getParcelableExtra(UsbManager.EXTRA_DEVICE)

    companion object {
        const val ACTION_PERMISSION = "com.serialconsole.USB_PERMISSION"
    }
}
