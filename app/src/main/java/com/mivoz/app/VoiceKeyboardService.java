package com.mivoz.app;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.ImageButton;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Locale;

public class VoiceKeyboardService extends InputMethodService implements RecognitionListener {

    private SpeechRecognizer recognizer;
    private boolean listening = false;
    private ImageButton micButton;
    private TextView status;

    /** Text right before the cursor when dictation started (to decide spaces and capitals). */
    private String contextBefore = "";

    // ---------- Keyboard view ----------

    @Override
    public View onCreateInputView() {
        View v = getLayoutInflater().inflate(R.layout.keyboard, null);
        micButton = v.findViewById(R.id.mic);
        status = v.findViewById(R.id.status);

        micButton.setOnClickListener(x -> {
            if (listening) stopListening(); else startListening();
        });
        v.findViewById(R.id.space).setOnClickListener(x -> commit(" "));
        v.findViewById(R.id.comma).setOnClickListener(x -> commit(","));
        v.findViewById(R.id.period).setOnClickListener(x -> commit("."));
        v.findViewById(R.id.question).setOnClickListener(x -> commit("?"));
        v.findViewById(R.id.backspace).setOnClickListener(x -> backspace());
        v.findViewById(R.id.backspace).setOnLongClickListener(x -> { deleteWord(); return true; });
        v.findViewById(R.id.enter).setOnClickListener(x -> enter());
        v.findViewById(R.id.switch_kb).setOnClickListener(x -> switchKeyboard());

        updateUi();
        return v;
    }

    @Override
    public void onFinishInputView(boolean finishingInput) {
        super.onFinishInputView(finishingInput);
        cancelListening();
    }

    @Override
    public void onDestroy() {
        if (recognizer != null) {
            recognizer.destroy();
            recognizer = null;
        }
        super.onDestroy();
    }

    // ---------- Keys ----------

    private void commit(String text) {
        InputConnection ic = getCurrentInputConnection();
        if (ic != null) ic.commitText(text, 1);
    }

    private void backspace() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        CharSequence selected = ic.getSelectedText(0);
        if (selected != null && selected.length() > 0) {
            ic.commitText("", 1);
        } else {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL);
        }
    }

    private void deleteWord() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        CharSequence before = ic.getTextBeforeCursor(100, 0);
        if (before == null || before.length() == 0) return;
        int end = before.length();
        int i = end;
        while (i > 0 && Character.isWhitespace(before.charAt(i - 1))) i--;
        while (i > 0 && !Character.isWhitespace(before.charAt(i - 1))) i--;
        ic.deleteSurroundingText(end - i, 0);
    }

    private void enter() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        EditorInfo ei = getCurrentInputEditorInfo();
        int action = ei != null ? (ei.imeOptions & EditorInfo.IME_MASK_ACTION) : EditorInfo.IME_ACTION_NONE;
        boolean noAction = ei == null || (ei.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0;
        if (!noAction && action != EditorInfo.IME_ACTION_NONE
                && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
            ic.performEditorAction(action);
        } else {
            sendKeyChar('\n');
        }
    }

    private void switchKeyboard() {
        cancelListening();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && switchToPreviousInputMethod()) {
            return;
        }
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (imm != null) imm.showInputMethodPicker();
    }

    // ---------- Voice ----------

    private void startListening() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            setStatus("Falta permiso de micrófono. Abriendo MiVoz…");
            Intent i = new Intent(this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            setStatus("No hay servicio de voz. Instala o actualiza la app Google.");
            return;
        }
        if (recognizer == null) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this);
            recognizer.setRecognitionListener(this);
        }

        InputConnection ic = getCurrentInputConnection();
        CharSequence before = ic != null ? ic.getTextBeforeCursor(3, 0) : null;
        contextBefore = before != null ? before.toString() : "";

        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, speechLanguage());
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        intent.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());

        listening = true;
        updateUi();
        setStatus("Preparando…");
        recognizer.startListening(intent);
    }

    private String speechLanguage() {
        Locale l = Locale.getDefault();
        if ("es".equals(l.getLanguage())) return l.toLanguageTag();
        return "es-ES";
    }

    private void stopListening() {
        if (recognizer != null && listening) {
            recognizer.stopListening();
            setStatus("Procesando…");
        }
    }

    private void cancelListening() {
        if (recognizer != null && listening) recognizer.cancel();
        InputConnection ic = getCurrentInputConnection();
        if (ic != null) ic.finishComposingText();
        listening = false;
        updateUi();
    }

    /** Adds a leading space and capital letter when needed. */
    private String format(String text) {
        text = text.trim();
        if (text.isEmpty()) return text;
        String trimmedBefore = contextBefore.replaceAll("\\s+$", "");
        boolean startOfSentence = trimmedBefore.isEmpty()
                || trimmedBefore.endsWith(".") || trimmedBefore.endsWith("?")
                || trimmedBefore.endsWith("!") || contextBefore.endsWith("\n");
        if (startOfSentence) {
            text = text.substring(0, 1).toUpperCase(Locale.getDefault()) + text.substring(1);
        }
        boolean needsSpace = !contextBefore.isEmpty()
                && !Character.isWhitespace(contextBefore.charAt(contextBefore.length() - 1));
        return needsSpace ? " " + text : text;
    }

    private static String firstResult(Bundle b) {
        if (b == null) return "";
        ArrayList<String> list = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return (list != null && !list.isEmpty() && list.get(0) != null) ? list.get(0) : "";
    }

    @Override
    public void onReadyForSpeech(Bundle params) {
        setStatus("Habla ahora…");
    }

    @Override
    public void onBeginningOfSpeech() {
        setStatus("Escuchando…");
    }

    @Override
    public void onRmsChanged(float rmsdB) {
        if (micButton == null || !listening) return;
        float level = Math.max(0f, Math.min(10f, rmsdB));
        float scale = 1f + level / 40f;
        micButton.setScaleX(scale);
        micButton.setScaleY(scale);
    }

    @Override
    public void onBufferReceived(byte[] buffer) { }

    @Override
    public void onEndOfSpeech() {
        setStatus("Procesando…");
    }

    @Override
    public void onPartialResults(Bundle partialResults) {
        String text = firstResult(partialResults);
        InputConnection ic = getCurrentInputConnection();
        if (ic != null && !text.trim().isEmpty()) ic.setComposingText(format(text), 1);
    }

    @Override
    public void onResults(Bundle results) {
        String text = format(firstResult(results));
        InputConnection ic = getCurrentInputConnection();
        if (ic != null) {
            if (text.isEmpty()) ic.finishComposingText();
            else ic.commitText(text + " ", 1);
        }
        listening = false;
        updateUi();
        setStatus("Toca el micrófono para hablar");
    }

    @Override
    public void onError(int error) {
        if (!listening) return;
        listening = false;
        InputConnection ic = getCurrentInputConnection();
        if (ic != null) ic.finishComposingText();
        updateUi();
        switch (error) {
            case SpeechRecognizer.ERROR_NO_MATCH:
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                setStatus("No te escuché. Toca el micrófono e intenta otra vez.");
                break;
            case SpeechRecognizer.ERROR_NETWORK:
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                setStatus("Sin conexión. Revisa tu internet.");
                break;
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                setStatus("Falta permiso de micrófono. Abre la app MiVoz.");
                break;
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                if (recognizer != null) { recognizer.destroy(); recognizer = null; }
                setStatus("Estaba ocupado. Toca el micrófono otra vez.");
                break;
            default:
                setStatus("Algo falló (" + error + "). Intenta otra vez.");
        }
    }

    @Override
    public void onEvent(int eventType, Bundle params) { }

    // ---------- UI ----------

    private void setStatus(String s) {
        if (status != null) status.setText(s);
    }

    private void updateUi() {
        if (micButton == null) return;
        micButton.setBackgroundResource(listening ? R.drawable.mic_bg_active : R.drawable.mic_bg);
        if (!listening) {
            micButton.setScaleX(1f);
            micButton.setScaleY(1f);
        }
    }
}
