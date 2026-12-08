package com.example.voicebubbleime

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ImageView

class VoiceKeyboardService : InputMethodService() {

    private lateinit var windowManager: WindowManager
    private var floatingButton: ImageView? = null
    private var speechRecognizer: SpeechRecognizer? = null

    private val handler = Handler(Looper.getMainLooper())
    private var pendingSingleTapRunnable: Runnable? = null

    private var isListening = false
    private var isContinuousMode = false
    private var lastPartialText = ""
    private var lastTapTime = 0L

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        initSpeechRecognizer()
    }

    override fun onCreateInputView(): View? {
        return null
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        showFloatingButton()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        removeFloatingButton()
    }

    private fun createCircleBackground(colorHex: String): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(colorHex))
        }
    }

    private fun updateButtonColor(colorHex: String) {
        floatingButton?.background = createCircleBackground(colorHex)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showFloatingButton() {
        if (floatingButton != null) return

        val sizePx = 180

        floatingButton = ImageView(this).apply {
            setImageResource(android.R.drawable.ic_btn_speak_now)
            setColorFilter(Color.WHITE)
            setPadding(42, 42, 42, 42)
            background = createCircleBackground("#2196F3")
            scaleType = ImageView.ScaleType.FIT_CENTER
        }

        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 400
            y = 900
        }

        floatingButton?.setOnTouchListener(object : View.OnTouchListener {
            private var initialX = 0
            private var initialY = 0
            private var initialTouchX = 0f
            private var initialTouchY = 0f
            private var downTime = 0L
            private var isDragging = false

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = params.x
                        initialY = params.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        downTime = System.currentTimeMillis()
                        isDragging = false

                        if (!isContinuousMode && !isListening) {
                            startListening(continuous = false, colorHex = "#F44336")
                        }
                        return true
                    }

                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - initialTouchX).toInt()
                        val dy = (event.rawY - initialTouchY).toInt()
                        if (Math.abs(dx) > 16 || Math.abs(dy) > 16) {
                            isDragging = true
                            params.x = initialX + dx
                            params.y = initialY + dy
                            windowManager.updateViewLayout(floatingButton, params)
                        }
                        return true
                    }

                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (isDragging) {
                            return true
                        }

                        val now = System.currentTimeMillis()
                        val pressDuration = now - downTime

                        // كشف النقرتين المتتاليتين للتحويل إلى الكيبورد
                        if (now - lastTapTime < 280L) {
                            lastTapTime = 0L
                            pendingSingleTapRunnable?.let { handler.removeCallbacks(it) }
                            pendingSingleTapRunnable = null
                            stopListening()
                            switchToNormalKeyboard()
                            return true
                        }

                        lastTapTime = now

                        // إذا كان في وضع الاستماع المستمر بنقرة واحدة، نقرة ثانية توقفه
                        if (isContinuousMode && pressDuration < 260L) {
                            val toggleOffRunnable = Runnable {
                                stopListening()
                            }
                            pendingSingleTapRunnable = toggleOffRunnable
                            handler.postDelayed(toggleOffRunnable, 280L)
                            return true
                        }

                        // نقرة سريعة لبدء وضع الاستماع المستمر حتى النقرة التالية
                        if (!isContinuousMode && pressDuration < 260L) {
                            val toggleOnRunnable = Runnable {
                                startListening(continuous = true, colorHex = "#FF9800")
                            }
                            pendingSingleTapRunnable = toggleOnRunnable
                            handler.postDelayed(toggleOnRunnable, 280L)
                            return true
                        }

                        // نهاية الضغط المطول: إيقاف التسجيل فور رفع الإصبع
                        if (!isContinuousMode) {
                            stopListening()
                        }
                        return true
                    }
                }
                return false
            }
        })

        try {
            windowManager.addView(floatingButton, params)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun switchToNormalKeyboard() {
        removeFloatingButton()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                switchToPreviousInputMethod()
            } else {
                val imeManager = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                imeManager.showInputMethodPicker()
            }
        } catch (e: Exception) {
            val imeManager = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imeManager.showInputMethodPicker()
        }
    }

    private fun removeFloatingButton() {
        pendingSingleTapRunnable?.let { handler.removeCallbacks(it) }
        pendingSingleTapRunnable = null
        stopListening()
        floatingButton?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
            floatingButton = null
        }
    }

    private fun initSpeechRecognizer() {
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
        speechRecognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                updateButtonColor(if (isContinuousMode) "#FF9800" else "#F44336")
            }

            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                if (isListening) {
                    startRecognitionIntent()
                }
            }

            override fun onError(error: Int) {
                if (isListening) {
                    startRecognitionIntent()
                } else {
                    updateButtonColor("#2196F3")
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                if (!matches.isNullOrEmpty()) {
                    val currentText = matches[0]
                    currentInputConnection?.setComposingText(currentText, 1)
                    lastPartialText = currentText
                }
            }

            override fun onResults(results: Bundle?) {
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                if (!matches.isNullOrEmpty()) {
                    val finalText = matches[0] + " "
                    currentInputConnection?.commitText(finalText, 1)
                    lastPartialText = ""
                }
                if (isListening) {
                    startRecognitionIntent()
                } else {
                    updateButtonColor("#2196F3")
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
    }

    private fun startListening(continuous: Boolean, colorHex: String) {
        isListening = true
        isContinuousMode = continuous
        lastPartialText = ""
        updateButtonColor(colorHex)
        startRecognitionIntent()
    }

    private fun startRecognitionIntent() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "nl-NL")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES,
                    arrayListOf("nl-NL", "ar-SA", "tr-TR", "en-US")
                )
            }
        }
        speechRecognizer?.startListening(intent)
    }

    private fun stopListening() {
        isListening = false
        isContinuousMode = false
        speechRecognizer?.stopListening()
        if (lastPartialText.isNotEmpty()) {
            currentInputConnection?.commitText("$lastPartialText ", 1)
            lastPartialText = ""
        }
        updateButtonColor("#2196F3")
    }

    override fun onDestroy() {
        super.onDestroy()
        removeFloatingButton()
        speechRecognizer?.destroy()
    }
}
