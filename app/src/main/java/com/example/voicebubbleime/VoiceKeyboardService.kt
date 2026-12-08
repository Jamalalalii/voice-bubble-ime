package com.example.voicebubbleime

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.ImageView
import java.util.Locale
import kotlin.math.abs

class VoiceKeyboardService : InputMethodService() {

    private enum class Mode {
        IDLE,
        HOLD_TO_TALK,
        CONTINUOUS
    }

    private var windowManager: WindowManager? = null
    private var bubbleView: View? = null
    private var bubbleBackground: GradientDrawable? = null
    private var bubbleParams: WindowManager.LayoutParams? = null

    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening = false
    private var currentMode = Mode.IDLE

    // تتبع النص الجزئي المكتوب حالياً لتحديثه أو استبداله بسلاسة عند وصول النتيجة النهائية
    private var lastCommittedPartial = ""
    private var shouldRestartContinuous = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private var doubleTapCount = 0
    private val resetDoubleTapRunnable = Runnable { doubleTapCount = 0 }

    // اللغات الأربع المستهدفة
    private val supportedLanguages = arrayListOf("nl-NL", "ar", "tr-TR", "en-US")
    private var currentLanguageIndex = 0

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        initSpeechRecognizer()
    }

    override fun onStartInputView(info: android.view.inputmethod.EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        showFloatingBubble()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        stopListeningSession(restartContinuous = false)
        currentMode = Mode.IDLE
        updateBubbleAppearance()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopListeningSession(restartContinuous = false)
        speechRecognizer?.destroy()
        speechRecognizer = null
        removeFloatingBubble()
        mainHandler.removeCallbacksAndMessages(null)
    }

    private fun initSpeechRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return
        speechRecognizer?.destroy()
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    isListening = true
                    lastCommittedPartial = ""
                    updateBubbleAppearance()
                }

                override fun onBeginningOfSpeech() {}

                override fun onRmsChanged(rmsdB: Float) {}

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    isListening = false
                    updateBubbleAppearance()
                }

                override fun onError(error: Int) {
                    isListening = false
                    clearPartialTextIfNeeded()

                    // في حال فشل لغة معينة أو عدم تطابق الصوت، جرّب اللغة التالية في وضع الاستماع المستمر
                    if (currentMode == Mode.CONTINUOUS && shouldRestartContinuous) {
                        if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED) {
                            currentLanguageIndex = (currentLanguageIndex + 1) % supportedLanguages.size
                        }
                        mainHandler.postDelayed({
                            if (currentMode == Mode.CONTINUOUS && shouldRestartContinuous) {
                                startSpeechSession()
                            }
                        }, 300)
                    } else {
                        currentMode = Mode.IDLE
                        updateBubbleAppearance()
                    }
                }

                override fun onResults(results: Bundle?) {
                    isListening = false
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val bestText = matches?.firstOrNull()?.trim().orEmpty()

                    if (bestText.isNotEmpty()) {
                        commitFinalText(bestText)
                    } else {
                        clearPartialTextIfNeeded()
                    }

                    if (currentMode == Mode.CONTINUOUS && shouldRestartContinuous) {
                        mainHandler.postDelayed({
                            if (currentMode == Mode.CONTINUOUS && shouldRestartContinuous) {
                                startSpeechSession()
                            }
                        }, 200)
                    } else {
                        currentMode = Mode.IDLE
                        updateBubbleAppearance()
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val partialText = matches?.firstOrNull()?.trim().orEmpty()
                    if (partialText.isNotEmpty()) {
                        updatePartialText(partialText)
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
    }

    private fun buildRecognizerIntent(): Intent {
        val primaryLang = supportedLanguages[currentLanguageIndex]
        return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, primaryLang)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, primaryLang)
            putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, false)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)

            // تمرير قائمة اللغات الأربع لدعم الهولندية والعربية والتركية والإنجليزية
            putStringArrayListExtra(
                RecognizerIntent.EXTRA_ADDITIONAL_LANGUAGES,
                ArrayList(supportedLanguages)
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                putExtra("android.speech.extra.ENABLE_LANGUAGE_SWITCH", true)
            }
        }
    }

    private fun startSpeechSession() {
        if (speechRecognizer == null) {
            initSpeechRecognizer()
        }
        val recognizer = speechRecognizer ?: return
        lastCommittedPartial = ""
        try {
            recognizer.cancel()
            recognizer.startListening(buildRecognizerIntent())
        } catch (_: Exception) {
            isListening = false
            updateBubbleAppearance()
        }
    }

    private fun stopListeningSession(restartContinuous: Boolean) {
        shouldRestartContinuous = restartContinuous
        isListening = false
        try {
            speechRecognizer?.stopListening()
        } catch (_: Exception) {
        }
        updateBubbleAppearance()
    }

    private fun updatePartialText(newPartial: String) {
        val ic = currentInputConnection ?: return
        if (newPartial == lastCommittedPartial) return

        // حذف النص الجزئي السابق إذا تم إرساله عبر setComposingText أو commitText
        if (lastCommittedPartial.isNotEmpty()) {
            ic.deleteSurroundingText(lastCommittedPartial.length, 0)
        }
        ic.commitText(newPartial, 1)
        lastCommittedPartial = newPartial
    }

    private fun clearPartialTextIfNeeded() {
        val ic = currentInputConnection ?: return
        if (lastCommittedPartial.isNotEmpty()) {
            ic.deleteSurroundingText(lastCommittedPartial.length, 0)
            lastCommittedPartial = ""
        }
    }

    private fun commitFinalText(finalText: String) {
        val ic = currentInputConnection ?: return
        if (lastCommittedPartial.isNotEmpty()) {
            ic.deleteSurroundingText(lastCommittedPartial.length, 0)
            lastCommittedPartial = ""
        }
        ic.commitText("$finalText ", 1)
    }

    private fun switchToDefaultKeyboard() {
        stopListeningSession(restartContinuous = false)
        currentMode = Mode.IDLE
        updateBubbleAppearance()

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                switchToPreviousInputMethod()
                return
            }
        } catch (_: Exception) {
        }

        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showInputMethodPicker()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showFloatingBubble() {
        if (bubbleView != null) return

        val wm = windowManager ?: return
        val sizePx = dpToPx(60)

        bubbleBackground = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#2196F3")) // أزرق في وضع الخمول
        }

        val container = FrameLayout(this).apply {
            background = bubbleBackground
            elevation = dpToPx(8).toFloat()
        }

        val micIcon = ImageView(this).apply {
            setImageResource(android.R.drawable.ic_btn_speak_now)
            setColorFilter(Color.WHITE)
            val pad = dpToPx(15)
            setPadding(pad, pad, pad, pad)
        }
        container.addView(
            micIcon,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dpToPx(24)
            y = dpToPx(220)
        }

        var initialX = 0
        var initialY = 0
        var downRawX = 0f
        var downRawY = 0f
        var isDragging = false
        var isLongPressTriggered = false

        val longPressRunnable = Runnable {
            isLongPressTriggered = true
            vibrateShort()
            currentMode = Mode.HOLD_TO_TALK
            shouldRestartContinuous = false
            updateBubbleAppearance()
            startSpeechSession()
        }

        container.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    downRawX = event.rawX
                    downRawY = event.rawY
                    isDragging = false
                    isLongPressTriggered = false
                    mainHandler.postDelayed(longPressRunnable, 350)
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (!isDragging && (abs(dx) > dpToPx(8) || abs(dy) > dpToPx(8))) {
                        isDragging = true
                        mainHandler.removeCallbacks(longPressRunnable)
                    }
                    if (isDragging) {
                        params.x = initialX + dx
                        params.y = initialY + dy
                        try {
                            wm.updateViewLayout(container, params)
                        } catch (_: Exception) {
                        }
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    mainHandler.removeCallbacks(longPressRunnable)

                    if (isLongPressTriggered) {
                        // رفع الإصبع في وضع الضغط المطول: إيقاف فوري وإدراج النتيجة
                        shouldRestartContinuous = false
                        stopListeningSession(restartContinuous = false)
                        currentMode = Mode.IDLE
                        updateBubbleAppearance()
                        return@setOnTouchListener true
                    }

                    if (!isDragging && event.actionMasked == MotionEvent.ACTION_UP) {
                        doubleTapCount++
                        if (doubleTapCount >= 2) {
                            mainHandler.removeCallbacks(resetDoubleTapRunnable)
                            doubleTapCount = 0
                            vibrateShort()
                            switchToDefaultKeyboard()
                        } else {
                            mainHandler.postDelayed(resetDoubleTapRunnable, 280)
                            mainHandler.postDelayed({
                                if (doubleTapCount == 1) {
                                    doubleTapCount = 0
                                    handleSingleTap()
                                }
                            }, 290)
                        }
                    }
                    true
                }

                else -> false
            }
        }

        bubbleParams = params
        bubbleView = container

        try {
            wm.addView(container, params)
        } catch (_: Exception) {
            bubbleView = null
        }
    }

    private fun handleSingleTap() {
        vibrateShort()
        if (currentMode == Mode.CONTINUOUS) {
            // نقرة ثانية لإيقاف الاستماع المستمر
            shouldRestartContinuous = false
            stopListeningSession(restartContinuous = false)
            currentMode = Mode.IDLE
            updateBubbleAppearance()
        } else {
            // نقرة واحدة لتفعيل الاستماع المستمر
            currentMode = Mode.CONTINUOUS
            shouldRestartContinuous = true
            updateBubbleAppearance()
            startSpeechSession()
        }
    }

    private fun removeFloatingBubble() {
        val view = bubbleView ?: return
        try {
            windowManager?.removeView(view)
        } catch (_: Exception) {
        } finally {
            bubbleView = null
            bubbleBackground = null
            bubbleParams = null
        }
    }

    private fun updateBubbleAppearance() {
        val colorHex = when (currentMode) {
            Mode.HOLD_TO_TALK -> "#F44336" // أحمر أثناء الضغط المطول
            Mode.CONTINUOUS -> "#FF9800"  // برتقالي أثناء الاستماع المستمر
            Mode.IDLE -> "#2196F3"        // أزرق في وضع الخمول
        }
        bubbleBackground?.setColor(Color.parseColor(colorHex))
    }

    private fun vibrateShort() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator?.vibrate(
                    VibrationEffect.createOneShot(25, VibrationEffect.DEFAULT_AMPLITUDE)
                )
            } else {
                @Suppress("DEPRECATION")
                val vib = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vib?.vibrate(
                        VibrationEffect.createOneShot(25, VibrationEffect.DEFAULT_AMPLITUDE)
                    )
                } else {
                    @Suppress("DEPRECATION")
                    vib?.vibrate(25)
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }
}
ntinuous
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
