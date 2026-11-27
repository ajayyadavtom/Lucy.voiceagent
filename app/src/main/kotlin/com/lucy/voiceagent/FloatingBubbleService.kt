package com.lucy.voiceagent

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.annotation.SuppressLint
import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.os.Build
import android.os.IBinder
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.io.FileOutputStream

/**
 * FloatingBubbleService: Single-shot Tap-to-Talk floating bubble overlay (`TYPE_APPLICATION_OVERLAY`).
 * Uses atomic `isBusy` flag to guarantee exactly ONE 4-second recording session per tap.
 * Zero auto-restarting background loops or continuous listening threads.
 */
class FloatingBubbleService : Service() {

	private lateinit var windowManager: WindowManager
	private lateinit var bubbleView: View
	private lateinit var params: WindowManager.LayoutParams
	private var pulseAnimator: ObjectAnimator? = null

	private val serviceScope = CoroutineScope(Dispatchers.Default + Job())

	@Volatile
	private var isBusy = false

	private var currentLanguage = "en-IN" // "en-IN" or "te-IN"

	override fun onBind(intent: Intent?): IBinder? = null

	@SuppressLint("InflateParams")
	override fun onCreate() {
		super.onCreate()
		windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
		bubbleView = LayoutInflater.from(this).inflate(R.layout.floating_bubble_layout, null)

		val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
			WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
		} else {
			WindowManager.LayoutParams.TYPE_PHONE
		}

		params = WindowManager.LayoutParams(
			WindowManager.LayoutParams.WRAP_CONTENT,
			WindowManager.LayoutParams.WRAP_CONTENT,
			type,
			WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
			PixelFormat.TRANSLUCENT
		).apply {
			gravity = Gravity.TOP or Gravity.START
			x = 100
			y = 200
		}

		val bubbleIcon = bubbleView.findViewById<ImageView>(R.id.bubble_icon)
		setupPulsatingAnimation(bubbleIcon)

		bubbleIcon.setOnLongClickListener {
			if (isBusy) return@setOnLongClickListener true
			currentLanguage = if (currentLanguage == "en-IN") "te-IN" else "en-IN"
			val langName = if (currentLanguage == "te-IN") "Telugu (te-IN)" else "English (en-IN)"
			Toast.makeText(this, "Language: $langName", Toast.LENGTH_SHORT).show()
			Log.d("LucyVoice", "Language toggled to: $langName")
			true
		}

		bubbleIcon.setOnTouchListener(object : View.OnTouchListener {
			private var initialX = 0
			private var initialY = 0
			private var initialTouchX = 0f
			private var initialTouchY = 0f

			override fun onTouch(v: View, event: MotionEvent): Boolean {
				when (event.action) {
					MotionEvent.ACTION_DOWN -> {
						initialX = params.x
						initialY = params.y
						initialTouchX = event.rawX
						initialTouchY = event.rawY
						return false
					}
					MotionEvent.ACTION_MOVE -> {
						params.x = initialX + (event.rawX - initialTouchX).toInt()
						params.y = initialY + (event.rawY - initialTouchY).toInt()
						windowManager.updateViewLayout(bubbleView, params)
						return true
					}
					MotionEvent.ACTION_UP -> {
						val diffX = Math.abs(event.rawX - initialTouchX)
						val diffY = Math.abs(event.rawY - initialTouchY)
						if (diffX < 10 && diffY < 10) {
							v.performClick()
							if (!isBusy) {
								startSingleShotVoiceCapture()
							}
						}
						return true
					}
				}
				return false
			}
		})

		windowManager.addView(bubbleView, params)
		Timber.d("FloatingBubbleService created")
	}

	private fun setupPulsatingAnimation(view: View) {
		val scaleX = PropertyValuesHolder.ofFloat(View.SCALE_X, 1.0f, 1.25f)
		val scaleY = PropertyValuesHolder.ofFloat(View.SCALE_Y, 1.0f, 1.25f)
		pulseAnimator = ObjectAnimator.ofPropertyValuesHolder(view, scaleX, scaleY).apply {
			duration = 600
			repeatCount = ObjectAnimator.INFINITE
			repeatMode = ObjectAnimator.REVERSE
		}
	}

	private fun startPulsating() {
		pulseAnimator?.start()
	}

	private fun stopPulsating() {
		pulseAnimator?.cancel()
		bubbleView.findViewById<View>(R.id.bubble_icon).scaleX = 1.0f
		bubbleView.findViewById<View>(R.id.bubble_icon).scaleY = 1.0f
	}

	/**
	 * Single-shot voice capture:
	 * Records exactly 4 seconds of PCM audio into context.cacheDir/voice_input.wav,
	 * completely stops/releases AudioRecord, calls VoicePipeline.process(), and returns to IDLE state.
	 */
	@SuppressLint("MissingPermission")
	private fun startSingleShotVoiceCapture() {
		if (isBusy) return
		isBusy = true

		// 1. Play start chime
		try {
			val toneGen = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 100)
			toneGen.startTone(ToneGenerator.TONE_PROP_BEEP, 150)
		} catch (e: Exception) {
			Log.e("LucyVoice", "Error playing chime tone", e)
		}

		startPulsating()
		Toast.makeText(this, "Listening... ($currentLanguage)", Toast.LENGTH_SHORT).show()
		Log.d("LucyVoice", "Single-shot recording 4s audio into voice_input.wav...")

		serviceScope.launch(Dispatchers.IO) {
			val sampleRate = 16000
			val totalSamples = sampleRate * 4 // Exactly 4 seconds
			val bufferSize = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)

			val audioRecord = AudioRecord(
				MediaRecorder.AudioSource.MIC,
				sampleRate,
				AudioFormat.CHANNEL_IN_MONO,
				AudioFormat.ENCODING_PCM_16BIT,
				maxOf(bufferSize, 8192)
			)

			val pcmBuffer = ByteArray(totalSamples * 2)
			audioRecord.startRecording()

			var readBytes = 0
			while (readBytes < pcmBuffer.size && isBusy) {
				val read = audioRecord.read(pcmBuffer, readBytes, pcmBuffer.size - readBytes)
				if (read > 0) readBytes += read else break
			}

			// Fully stop and release AudioRecord immediately
			try {
				audioRecord.stop()
			} catch (e: Exception) {
				Timber.e(e, "Error stopping AudioRecord")
			}
			audioRecord.release()

			withContext(Dispatchers.Main) {
				stopPulsating()
			}

			// Write to cacheDir/voice_input.wav
			val rawFile = File(cacheDir, "voice_input.raw")
			val wavFile = File(cacheDir, "voice_input.wav")
			FileOutputStream(rawFile).use { it.write(pcmBuffer, 0, readBytes) }

			rawToWaveFile(rawFile, wavFile, sampleRate = sampleRate)

			Log.d("LucyVoice", "Recording completed. Input WAV: ${wavFile.absolutePath}. Processing pipeline...")

			// Launch VoicePipeline
			VoicePipeline.process(this@FloatingBubbleService, wavFile, currentLanguage)

			// Pipeline finished -> Return to IDLE state
			isBusy = false
			Log.d("LucyVoice", "Single-shot process completed. Returned to IDLE state.")
		}
	}

	private fun rawToWaveFile(rawFile: File, waveFile: File, sampleRate: Int = 16000) {
		val rawData = rawFile.readBytes()
		val totalAudioLen = rawData.size.toLong()
		val totalDataLen = totalAudioLen + 36
		val byteRate = (sampleRate * 1 * 16 / 8).toLong()

		val header = ByteArray(44)
		header[0] = 'R'.code.toByte()
		header[1] = 'I'.code.toByte()
		header[2] = 'F'.code.toByte()
		header[3] = 'F'.code.toByte()
		header[4] = (totalDataLen and 0xff).toByte()
		header[5] = ((totalDataLen shr 8) and 0xff).toByte()
		header[6] = ((totalDataLen shr 16) and 0xff).toByte()
		header[7] = ((totalDataLen shr 24) and 0xff).toByte()
		header[8] = 'W'.code.toByte()
		header[9] = 'A'.code.toByte()
		header[10] = 'V'.code.toByte()
		header[11] = 'E'.code.toByte()
		header[12] = 'f'.code.toByte()
		header[13] = 'm'.code.toByte()
		header[14] = 't'.code.toByte()
		header[15] = ' '.code.toByte()
		header[16] = 16
		header[17] = 0
		header[18] = 0
		header[19] = 0
		header[20] = 1
		header[21] = 0
		header[22] = 1
		header[23] = 0
		header[24] = (sampleRate and 0xff).toByte()
		header[25] = ((sampleRate shr 8) and 0xff).toByte()
		header[26] = ((sampleRate shr 16) and 0xff).toByte()
		header[27] = ((sampleRate shr 24) and 0xff).toByte()
		header[28] = (byteRate and 0xff).toByte()
		header[29] = ((byteRate shr 8) and 0xff).toByte()
		header[30] = ((byteRate shr 16) and 0xff).toByte()
		header[31] = ((byteRate shr 24) and 0xff).toByte()
		header[32] = 2
		header[33] = 0
		header[34] = 16
		header[35] = 0
		header[36] = 'd'.code.toByte()
		header[37] = 'a'.code.toByte()
		header[38] = 't'.code.toByte()
		header[39] = 'a'.code.toByte()
		header[40] = (totalAudioLen and 0xff).toByte()
		header[41] = ((totalAudioLen shr 8) and 0xff).toByte()
		header[42] = ((totalAudioLen shr 16) and 0xff).toByte()
		header[43] = ((totalAudioLen shr 24) and 0xff).toByte()

		FileOutputStream(waveFile).use { out ->
			out.write(header)
			out.write(rawData)
		}
	}

	override fun onDestroy() {
		super.onDestroy()
		isBusy = false
		stopPulsating()
		if (::bubbleView.isInitialized) {
			windowManager.removeView(bubbleView)
		}
		serviceScope.cancel()
		Timber.d("FloatingBubbleService destroyed")
	}
}
