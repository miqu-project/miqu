package com.miqu.android.services;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.color.MaterialColors;
import com.miqu.android.services.ai.AiProviderPrefs;
import com.miqu.android.services.ai.AiSettingsActivity;
import com.miqu.android.services.ocr.OcrManagerActivity;
import com.miqu.android.services.ocr.TessDataManager;
import com.miqu.android.services.onnx.MiquOnnxService;
import com.miqu.android.services.sync.SyncForegroundService;
import com.miqu.android.services.voice.ModelDownloadManager;
import com.miqu.android.services.voice.ModelManagerActivity;

import java.io.File;

public class ServicesHomeActivity extends AppCompatActivity {
    private ModelDownloadManager modelDownloader;

    private TextView voiceSummaryText;
    private TextView voiceStatusPill;
    private TextView onnxSessionsPill;
    private TextView ocrSummaryText;
    private TextView ocrStatusPill;
    private TextView aiSummaryText;
    private TextView aiStatusPill;
    private TextView syncStatusPill;
    private TextView syncSummaryText;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_services_home);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        modelDownloader = new ModelDownloadManager(this);

        voiceSummaryText = findViewById(R.id.text_voice_summary);
        voiceStatusPill = findViewById(R.id.pill_voice_status);
        onnxSessionsPill = findViewById(R.id.pill_onnx_sessions);
        ocrSummaryText = findViewById(R.id.text_ocr_summary);
        ocrStatusPill = findViewById(R.id.pill_ocr_status);
        aiSummaryText = findViewById(R.id.text_ai_summary);
        aiStatusPill = findViewById(R.id.pill_ai_status);
        syncStatusPill = findViewById(R.id.pill_sync_status);
        syncSummaryText = findViewById(R.id.text_sync_summary);

        findViewById(R.id.card_voice_models).setOnClickListener(v ->
                startActivity(new Intent(this, ModelManagerActivity.class)));

        findViewById(R.id.card_onnx_host).setOnClickListener(v -> showOnnxInfoSheet());

        findViewById(R.id.card_ocr_engine).setOnClickListener(v ->
                startActivity(new Intent(this, OcrManagerActivity.class)));

        findViewById(R.id.card_ai_provider).setOnClickListener(v ->
                startActivity(new Intent(this, AiSettingsActivity.class)));

        findViewById(R.id.card_sync_daemon).setOnClickListener(v -> {
            Intent launch = getPackageManager().getLaunchIntentForPackage(SyncForegroundService.FRONTEND_PACKAGE);
            if (launch != null) {
                startActivity(launch);
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshUiState();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (modelDownloader != null) {
            modelDownloader.shutdown();
        }
    }

    private void refreshUiState() {
        boolean hasKitten = modelDownloader.getKittenDir().isDirectory()
                && hasModelFiles(modelDownloader.getKittenDir());
        boolean hasMoonshine = modelDownloader.getMoonshineDir().isDirectory()
                && hasModelFiles(modelDownloader.getMoonshineDir());
        boolean micOk = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;

        int packsReady = (hasKitten ? 1 : 0) + (hasMoonshine ? 1 : 0);
        if (packsReady == 2 && micOk) {
            setPillAttr(voiceStatusPill, "Offline",
                    com.google.android.material.R.attr.colorPrimaryContainer,
                    com.google.android.material.R.attr.colorOnPrimaryContainer);
            voiceSummaryText.setText("KittenTTS & Moonshine ready");
        } else if (packsReady > 0) {
            setPillAttr(voiceStatusPill, packsReady + "/2 packs",
                    com.google.android.material.R.attr.colorTertiaryContainer,
                    com.google.android.material.R.attr.colorOnTertiaryContainer);
            voiceSummaryText.setText((hasKitten ? "KittenTTS ready" : "TTS fallback")
                    + " · " + (hasMoonshine ? "Moonshine ready" : "STT fallback"));
        } else {
            setPillNeutral(voiceStatusPill, "Fallback");
            voiceSummaryText.setText(micOk
                    ? "Using Android system TTS & STT"
                    : "System fallback · Mic permission needed");
        }

        int activeSessions = MiquOnnxService.getActiveSessionCount();
        int maxSessions = MiquOnnxService.MAX_CACHED_SESSIONS;
        onnxSessionsPill.setText(activeSessions + "/" + maxSessions);

        boolean ocrInstalled = TessDataManager.isInstalled(this);
        if (ocrInstalled) {
            String size = TessDataManager.getInstalledSizeLabel(this);
            setPillAttr(ocrStatusPill, "Ready",
                    com.google.android.material.R.attr.colorPrimaryContainer,
                    com.google.android.material.R.attr.colorOnPrimaryContainer);
            ocrSummaryText.setText("eng.traineddata · " + size);
        } else {
            setPillNeutral(ocrStatusPill, "Setup");
            ocrSummaryText.setText("Tap to download eng.traineddata (~4 MB)");
        }

        AiProviderPrefs.ProviderConfig aiCfg = AiProviderPrefs.resolve(this);
        if (aiCfg != null && aiCfg.isReady()) {
            setPillAttr(aiStatusPill, aiCfg.isLocal ? "Local" : "Cloud",
                    com.google.android.material.R.attr.colorTertiaryContainer,
                    com.google.android.material.R.attr.colorOnTertiaryContainer);
            String label = aiCfg.displayName + (aiCfg.model.isEmpty() ? "" : " · " + aiCfg.model);
            aiSummaryText.setText(label);
        } else {
            setPillNeutral(aiStatusPill, "Setup");
            aiSummaryText.setText("Tap to configure cloud or local LLM");
        }

        if (SyncForegroundService.isRunning()) {
            setPillAttr(syncStatusPill, "Active",
                    com.google.android.material.R.attr.colorPrimaryContainer,
                    com.google.android.material.R.attr.colorOnPrimaryContainer);
            syncSummaryText.setText("Running mTLS & Nearby sync · Tap to open MiquSync");
        } else {
            setPillNeutral(syncStatusPill, "Idle");
            syncSummaryText.setText("Starts on demand when MiquSync opens");
        }
    }

    private void showOnnxInfoSheet() {
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        View sheet = LayoutInflater.from(this).inflate(R.layout.bottom_sheet_onnx_info, null);
        TextView sessionsText = sheet.findViewById(R.id.sheet_onnx_sessions);
        TextView idleText = sheet.findViewById(R.id.sheet_onnx_idle);
        TextView maxSizeText = sheet.findViewById(R.id.sheet_onnx_max_size);

        sessionsText.setText(MiquOnnxService.getActiveSessionCount() + " / " + MiquOnnxService.MAX_CACHED_SESSIONS);
        idleText.setText((MiquOnnxService.IDLE_UNLOAD_MS / 60_000L) + " min · LRU");
        maxSizeText.setText((MiquOnnxService.MAX_MODEL_BYTES / (1024L * 1024L)) + " MB");

        sheet.findViewById(R.id.btn_sheet_close).setOnClickListener(v -> dialog.dismiss());
        dialog.setContentView(sheet);
        dialog.show();
    }

    private void setPillAttr(TextView pill, String text, int bgAttr, int fgAttr) {
        pill.setText(text);
        int bg = MaterialColors.getColor(pill, bgAttr);
        int fg = MaterialColors.getColor(pill, fgAttr);
        pill.setBackgroundTintList(ColorStateList.valueOf(bg));
        pill.setTextColor(fg);
    }

    private void setPillNeutral(TextView pill, String text) {
        setPillAttr(pill, text,
                com.google.android.material.R.attr.colorSurfaceContainerHigh,
                com.google.android.material.R.attr.colorOnSurfaceVariant);
    }

    private static boolean hasModelFiles(File dir) {
        String[] children = dir.list();
        return children != null && children.length > 0;
    }
}
