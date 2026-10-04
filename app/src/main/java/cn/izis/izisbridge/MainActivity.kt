package cn.izis.izisbridge

import android.os.Bundle
import android.serialport.SerialPort
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private lateinit var etDevicePath: EditText
    private lateinit var etPort: EditText
    private lateinit var tvStatus: TextView
    private lateinit var btnToggle: Button
    private lateinit var cbLogFrontend: CheckBox
    private lateinit var cbLogSerial: CheckBox
    private lateinit var tvLogs: TextView
    private lateinit var svLogs: ScrollView
    private lateinit var btnClearLogs: Button

    @Volatile private var isBridging = false
    private var serverSocket: ServerSocket? = null
    @Volatile private var clientSocket: Socket? = null
    private var serialPort: SerialPort? = null

    private val logBuffer = StringBuilder()
    private val maxLogChars = 4000
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        etDevicePath = findViewById(R.id.etDevicePath)
        etPort = findViewById(R.id.etPort)
        tvStatus = findViewById(R.id.tvStatus)
        btnToggle = findViewById(R.id.btnToggle)
        cbLogFrontend = findViewById(R.id.cbLogFrontend)
        cbLogSerial = findViewById(R.id.cbLogSerial)
        tvLogs = findViewById(R.id.tvLogs)
        svLogs = findViewById(R.id.svLogs)
        btnClearLogs = findViewById(R.id.btnClearLogs)

        if (etDevicePath.text.isEmpty()) etDevicePath.setText("/dev/ttyS1")
        if (etPort.text.isEmpty()) etPort.setText("5000")

        updateStatusText("Stopped")

        btnToggle.setOnClickListener {
            if (isBridging) stopBridge() else startBridge()
        }

        btnClearLogs.setOnClickListener {
            logBuffer.clear()
            tvLogs.text = ""
        }
    }

    private fun startBridge() {
        val devicePath = etDevicePath.text.toString().trim()
        val port = etPort.text.toString().trim().toIntOrNull()

        if (devicePath.isEmpty() || port == null || port !in 1..65535) {
            Toast.makeText(this, "Invalid device path or port", Toast.LENGTH_SHORT).show()
            return
        }

        try {
            // Configure root SU path for serial access if required on stock ROM
            SerialPort.setSuPath("/system/xbin/su")
            serialPort = SerialPort(File(devicePath), 115200)
            val serialIn = serialPort!!.inputStream
            val serialOut = serialPort!!.outputStream

            isBridging = true
            etDevicePath.isEnabled = false
            etPort.isEnabled = false
            btnToggle.text = "Stop Forwarding"
            updateStatusText("Listening on ${getDeviceIpAddress()}:$port...")

            // Dedicated Single-Reader Serial Pump: Prevents thread contention on UART RX
            thread(name = "SerialReaderThread") {
                val buffer = ByteArray(1024)
                while (isBridging) {
                    try {
                        val size = serialIn.read(buffer)
                        if (size > 0) {
                            val activeSocket = clientSocket
                            if (activeSocket != null && !activeSocket.isClosed) {
                                try {
                                    val tcpOut = activeSocket.getOutputStream()
                                    tcpOut.write(buffer, 0, size)
                                    tcpOut.flush()
                                } catch (_: Exception) {
                                    disconnectActiveClient()
                                }
                            }

                            if (cbLogSerial.isChecked) {
                                val msg = String(buffer, 0, size, Charsets.US_ASCII).trim()
                                appendLog("BRD > APP", msg)
                            }
                        } else if (size == -1) {
                            break
                        }
                    } catch (_: Exception) {
                        break
                    }
                }
            }

            // TCP Server Listener: Manages one client connection at a time
            thread(name = "TcpServerThread") {
                try {
                    serverSocket = ServerSocket(port)
                    while (isBridging) {
                        val socket = serverSocket?.accept() ?: break

                        // Terminate existing client before accepting new one
                        disconnectActiveClient()
                        clientSocket = socket

                        val clientIp = socket.inetAddress.hostAddress
                        runOnUiThread {
                            updateStatusText("Connected: $clientIp")
                        }

                        // Read commands coming from Frontend/TCP -> write to Board Serial
                        val tcpIn = socket.getInputStream()
                        val tcpBuffer = ByteArray(1024)
                        try {
                            while (isBridging && clientSocket == socket) {
                                val size = tcpIn.read(tcpBuffer)
                                if (size <= 0) break

                                serialOut.write(tcpBuffer, 0, size)
                                serialOut.flush()

                                if (cbLogFrontend.isChecked) {
                                    val msg = String(tcpBuffer, 0, size, Charsets.US_ASCII).trim()
                                    appendLog("APP > BRD", msg)
                                }
                            }
                        } catch (_: Exception) {
                        } finally {
                            disconnectActiveClient()
                            if (isBridging) {
                                runOnUiThread {
                                    updateStatusText("Listening on ${getDeviceIpAddress()}:$port...")
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    if (isBridging) runOnUiThread { updateStatusText("Error: ${e.message}") }
                }
            }
        } catch (e: Exception) {
            updateStatusText("Init Failed: ${e.message}")
            resetUI()
        }
    }

    private fun disconnectActiveClient() {
        try {
            clientSocket?.close()
        } catch (_: Exception) {}
        clientSocket = null
    }

    private fun stopBridge() {
        isBridging = false
        disconnectActiveClient()
        try { serverSocket?.close() } catch (_: Exception) {}
        try { serialPort?.close() } catch (_: Exception) {}
        resetUI()
        updateStatusText("Stopped")
    }

    private fun resetUI() {
        runOnUiThread {
            isBridging = false
            etDevicePath.isEnabled = true
            etPort.isEnabled = true
            btnToggle.text = "Start Forwarding"
        }
    }

    private fun updateStatusText(status: String) {
        runOnUiThread {
            tvStatus.text = "Board IP: ${getDeviceIpAddress()}\nStatus: $status"
        }
    }

    private fun appendLog(tag: String, rawMsg: String) {
        if (rawMsg.isEmpty()) return
        runOnUiThread {
            val timestamp = timeFormat.format(Date())
            val line = "[$timestamp] $tag: $rawMsg\n"
            logBuffer.append(line)

            // Keep buffer bounded
            if (logBuffer.length > maxLogChars) {
                logBuffer.delete(0, logBuffer.length - maxLogChars)
            }

            tvLogs.text = logBuffer.toString()
            svLogs.post { svLogs.fullScroll(ScrollView.FOCUS_DOWN) }
        }
    }

    private fun getDeviceIpAddress(): String {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val intf = interfaces.nextElement()
                val addresses = intf.inetAddresses
                while (addresses.hasMoreElements()) {
                    val addr = addresses.nextElement()
                    if (!addr.isLoopbackAddress && addr is Inet4Address) {
                        return addr.hostAddress ?: "127.0.0.1"
                    }
                }
            }
        } catch (_: Exception) {}
        return "127.0.0.1"
    }

    override fun onDestroy() {
        super.onDestroy()
        stopBridge()
    }
}