package com.neo.mandarinlyric

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.util.Base64
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var etApiKey: EditText
    private lateinit var etModelName: EditText
    private lateinit var btnPickAudio: Button
    private lateinit var tvFileName: TextView
    private lateinit var layoutPlayer: LinearLayout
    private lateinit var btnPlayPause: Button
    private lateinit var seekBarAudio: SeekBar
    private lateinit var tvAudioTime: TextView
    private lateinit var btnTranslate: Button
    private lateinit var progressBar: ProgressBar
    private lateinit var tvStatus: TextView
    private lateinit var layoutActions: LinearLayout
    private lateinit var btnCopy: Button
    private lateinit var btnSaveLrc: Button
    private lateinit var tvResult: TextView

    private var selectedAudioUri: Uri? = null
    private var selectedFileName: String = "lirik_mandarin"
    private var mediaPlayer: MediaPlayer? = null
    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()

    private val pickAudioLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            selectedAudioUri = uri
            val info = getFileInfo(uri)
            selectedFileName = info.first.substringBeforeLast(".")
            val sizeMb = String.format(Locale.US, "%.2f", info.second / (1024.0 * 1024.0))
            tvFileName.text = "File: ${info.first} ($sizeMb MB)"
            setupMediaPlayer(uri)
        }
    }

    private val saveLrcLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(tvResult.text.toString().toByteArray(Charsets.UTF_8))
                }
                Toast.makeText(this, "File .LRC berhasil disimpan!", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, "Gagal menyimpan: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private val updateSeekBarTask = object : Runnable {
        override fun run() {
            mediaPlayer?.let { mp ->
                if (mp.isPlaying) {
                    seekBarAudio.progress = mp.currentPosition
                    tvAudioTime.text = formatTime(mp.currentPosition)
                    handler.postDelayed(this, 500)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        etApiKey = findViewById(R.id.etApiKey)
        etModelName = findViewById(R.id.etModelName)
        btnPickAudio = findViewById(R.id.btnPickAudio)
        tvFileName = findViewById(R.id.tvFileName)
        layoutPlayer = findViewById(R.id.layoutPlayer)
        btnPlayPause = findViewById(R.id.btnPlayPause)
        seekBarAudio = findViewById(R.id.seekBarAudio)
        tvAudioTime = findViewById(R.id.tvAudioTime)
        btnTranslate = findViewById(R.id.btnTranslate)
        progressBar = findViewById(R.id.progressBar)
        tvStatus = findViewById(R.id.tvStatus)
        layoutActions = findViewById(R.id.layoutActions)
        btnCopy = findViewById(R.id.btnCopy)
        btnSaveLrc = findViewById(R.id.btnSaveLrc)
        tvResult = findViewById(R.id.tvResult)

        val prefs = getSharedPreferences("mandarin_lyric_prefs", Context.MODE_PRIVATE)
        etApiKey.setText(prefs.getString("api_key", ""))
        etModelName.setText(prefs.getString("model_name", "gemini-3.8-flash"))

        btnPickAudio.setOnClickListener {
            pickAudioLauncher.launch(arrayOf("audio/*"))
        }

        btnPlayPause.setOnClickListener {
            mediaPlayer?.let { mp ->
                if (mp.isPlaying) {
                    mp.pause()
                    btnPlayPause.text = "Play"
                } else {
                    mp.start()
                    btnPlayPause.text = "Pause"
                    handler.post(updateSeekBarTask)
                }
            }
        }

        seekBarAudio.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    mediaPlayer?.seekTo(progress)
                    tvAudioTime.text = formatTime(progress)
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        btnTranslate.setOnClickListener {
            val apiKey = etApiKey.text.toString().trim()
            val modelName = etModelName.text.toString().trim().ifEmpty { "gemini-3.8-flash" }
            val audioUri = selectedAudioUri

            if (apiKey.isEmpty()) {
                Toast.makeText(this, "Masukkan API Key Google AI Studio dulu!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (audioUri == null) {
                Toast.makeText(this, "Pilih file lagu Mandarin terlebih dahulu!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            prefs.edit()
                .putString("api_key", apiKey)
                .putString("model_name", modelName)
                .apply()

            processAudioTranslation(audioUri, apiKey, modelName)
        }

        btnCopy.setOnClickListener {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = ClipData.newPlainText("Lirik Mandarin Indo", tvResult.text.toString())
            clipboard.setPrimaryClip(clip)
            Toast.makeText(this, "Lirik berhasil disalin!", Toast.LENGTH_SHORT).show()
        }

        btnSaveLrc.setOnClickListener {
            saveLrcLauncher.launch("${selectedFileName}.lrc")
        }
    }

    private fun setupMediaPlayer(uri: Uri) {
        mediaPlayer?.release()
        mediaPlayer = null
        try {
            mediaPlayer = MediaPlayer().apply {
                setDataSource(this@MainActivity, uri)
                prepare()
                setOnCompletionListener {
                    btnPlayPause.text = "Play"
                    seekBarAudio.progress = 0
                    tvAudioTime.text = "00:00"
                }
            }
            seekBarAudio.max = mediaPlayer?.duration ?: 0
            seekBarAudio.progress = 0
            tvAudioTime.text = "00:00"
            btnPlayPause.text = "Play"
            layoutPlayer.visibility = View.VISIBLE
        } catch (e: Exception) {
            layoutPlayer.visibility = View.GONE
        }
    }

    private fun processAudioTranslation(uri: Uri, apiKey: String, modelName: String) {
        btnTranslate.isEnabled = false
        progressBar.visibility = View.VISIBLE
        tvStatus.visibility = View.VISIBLE
        tvStatus.text = "Membaca file audio & mendengarkan vokal Mandarin..."

        executor.execute {
            try {
                val inputStream = contentResolver.openInputStream(uri)
                    ?: throw Exception("Gagal membuka file audio.")
                val audioBytes = inputStream.readBytes()
                inputStream.close()

                if (audioBytes.size > 15 * 1024 * 1024) {
                    throw Exception("Ukuran file terlalu besar (>15 MB). Gunakan format MP3/M4A standar.")
                }

                val mimeType = contentResolver.getType(uri) ?: "audio/mpeg"
                val base64Audio = Base64.encodeToString(audioBytes, Base64.NO_WRAP)

                runOnUiThread {
                    tvStatus.text = "Mentranskrip Hanzi, Pinyin & menerjemahkan ke Bahasa Indonesia..."
                }

                val promptText = """
                    Dengarkan lagu Mandarin/Tiongkok pada audio ini dari awal hingga akhir dengan sangat teliti.
                    Tugasmu adalah membuat transkrip lirik lengkap dan terjemahan Bahasa Indonesia yang sangat akurat, puitis, emosional, dan sesuai konteks makna aslinya (seperti kualitas terjemahan subtitle donghua/xianxia/wuxia profesional pada situs Anichin, hindari terjemahan kaku kata per kata, dan pahami peribahasa/chengyu serta metafora klasik Tiongkok).

                    Format output WAJIB per baris lirik sebagai berikut:
                    [mm:ss] Aksara Mandarin (Hanzi)
                    Pinyin (dengan tanda nada lengkap)
                    Terjemahan Bahasa Indonesia

                    Berikan baris kosong pemisah antar bait agar mudah dibaca. Jangan tambahkan pembuka atau penutup percakapan, langsung tampilkan lirik dari awal sampai selesai.
                """.trimIndent()

                val inlineDataObj = JSONObject().apply {
                    put("mime_type", mimeType)
                    put("data", base64Audio)
                }

                val partsArray = JSONArray().apply {
                    put(JSONObject().put("text", promptText))
                    put(JSONObject().put("inline_data", inlineDataObj))
                }

                val contentObj = JSONObject().apply {
                    put("role", "user")
                    put("parts", partsArray)
                }

                val generationConfig = JSONObject().apply {
                    put("temperature", 0.3)
                }

                val requestBody = JSONObject().apply {
                    put("contents", JSONArray().put(contentObj))
                    put("generationConfig", generationConfig)
                }

                val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$modelName:generateContent?key=$apiKey"
                val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    connectTimeout = 30000
                    readTimeout = 120000
                    doOutput = true
                }

                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(requestBody.toString())
                    writer.flush()
                }

                val responseCode = conn.responseCode
                val stream = if (responseCode in 200..299) conn.inputStream else conn.errorStream
                val responseText = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }

                if (responseCode !in 200..299) {
                    throw Exception("API Error ($responseCode): $responseText")
                }

                val jsonResponse = JSONObject(responseText)
                val candidates = jsonResponse.getJSONArray("candidates")
                val firstCandidate = candidates.getJSONObject(0)
                val content = firstCandidate.getJSONObject("content")
                val parts = content.getJSONArray("parts")
                val resultLyrics = parts.getJSONObject(0).getString("text").trim()

                runOnUiThread {
                    btnTranslate.isEnabled = true
                    progressBar.visibility = View.GONE
                    tvStatus.visibility = View.GONE
                    layoutActions.visibility = View.VISIBLE
                    tvResult.text = resultLyrics
                }

            } catch (e: Exception) {
                runOnUiThread {
                    btnTranslate.isEnabled = true
                    progressBar.visibility = View.GONE
                    tvStatus.visibility = View.VISIBLE
                    tvStatus.text = "Gagal memproses: ${e.message}"
                }
            }
        }
    }

    private fun getFileInfo(uri: Uri): Pair<String, Long> {
        var name = "lagu_mandarin.mp3"
        var size = 0L
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (cursor.moveToFirst()) {
                if (nameIdx != -1) name = cursor.getString(nameIdx)
                if (sizeIdx != -1) size = cursor.getLong(sizeIdx)
            }
        }
        return Pair(name, size)
    }

    private fun formatTime(ms: Int): String {
        val totalSeconds = ms / 1000
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(updateSeekBarTask)
        mediaPlayer?.release()
        mediaPlayer = null
        executor.shutdown()
    }
}
