package com.miqu.android.services.ocr;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.miqu.android.services.R;

import java.util.Locale;

public class OcrManagerActivity extends AppCompatActivity {
    private TextView statePill;
    private TextView statusText;
    private View progressRow;
    private LinearProgressIndicator progressBar;
    private TextView percentText;
    private MaterialButton actionBtn;
    private MaterialButton importBtn;
    private TessDataManager.DownloadHandle activeDownload;

    private final ActivityResultLauncher<Intent> filePickerLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                    Uri uri = result.getData().getData();
                    if (uri != null) {
                        importLocalFile(uri);
                    }
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_ocr_manager);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());

        statePill = findViewById(R.id.pill_ocr_state);
        statusText = findViewById(R.id.text_ocr_status);
        progressRow = findViewById(R.id.row_ocr_progress);
        progressBar = findViewById(R.id.progress_ocr);
        percentText = findViewById(R.id.text_ocr_percent);
        actionBtn = findViewById(R.id.btn_ocr_action);
        importBtn = findViewById(R.id.btn_ocr_import);

        TextView pathText = findViewById(R.id.text_ocr_path);
        pathText.setText(TessDataManager.getTessDataDir(this).getAbsolutePath());

        actionBtn.setOnClickListener(v -> handleActionClick());
        importBtn.setOnClickListener(v -> launchPicker());
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshUi();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (activeDownload != null) {
            activeDownload.cancel();
            activeDownload = null;
        }
    }

    private void handleActionClick() {
        if (activeDownload != null) {
            activeDownload.cancel();
            activeDownload = null;
            progressRow.setVisibility(View.GONE);
            refreshUi();
            return;
        }
        if (TessDataManager.isInstalled(this)) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle("Remove eng.traineddata?")
                    .setMessage("Apps using Miqu Services OCR will need this file again to extract text.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Remove", (d, w) -> {
                        if (TessDataManager.deleteTrainedData(this)) {
                            Toast.makeText(this, "OCR data removed", Toast.LENGTH_SHORT).show();
                        }
                        refreshUi();
                    })
                    .show();
            return;
        }
        startDownload();
    }

    private void startDownload() {
        progressRow.setVisibility(View.VISIBLE);
        progressBar.setIndeterminate(true);
        percentText.setText("…");
        statusText.setText("Connecting to GitHub (tessdata_fast)…");
        actionBtn.setText("Cancel download");
        actionBtn.setIconResource(R.drawable.ic_stop_24);
        importBtn.setEnabled(false);
        setPillStyle("Downloading",
                com.google.android.material.R.attr.colorSecondaryContainer,
                com.google.android.material.R.attr.colorOnSecondaryContainer);

        activeDownload = TessDataManager.downloadEngTrainedData(this, new TessDataManager.DownloadCallback() {
            @Override
            public void onProgress(int percent, long downloadedBytes, long totalBytes) {
                if (percent >= 0) {
                    progressBar.setIndeterminate(false);
                    progressBar.setProgress(percent);
                    percentText.setText(percent + "%");
                    statusText.setText(String.format(Locale.US,
                            "Downloading… %.1f / %.1f MB",
                            downloadedBytes / (1024.0 * 1024.0),
                            totalBytes / (1024.0 * 1024.0)));
                } else {
                    statusText.setText(String.format(Locale.US,
                            "Downloading… %.1f MB", downloadedBytes / (1024.0 * 1024.0)));
                }
            }

            @Override
            public void onSuccess() {
                activeDownload = null;
                progressRow.setVisibility(View.GONE);
                importBtn.setEnabled(true);
                Toast.makeText(OcrManagerActivity.this, "Tesseract OCR data installed", Toast.LENGTH_SHORT).show();
                refreshUi();
            }

            @Override
            public void onError(@NonNull String message) {
                activeDownload = null;
                progressRow.setVisibility(View.GONE);
                importBtn.setEnabled(true);
                statusText.setText(message);
                setPillStyle("Failed",
                        com.google.android.material.R.attr.colorErrorContainer,
                        com.google.android.material.R.attr.colorOnErrorContainer);
                actionBtn.setText("Retry download");
                actionBtn.setIconResource(R.drawable.ic_download_24);
            }
        });
    }

    private void launchPicker() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType("*/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        filePickerLauncher.launch(Intent.createChooser(intent, "Select eng.traineddata"));
    }

    private void importLocalFile(@NonNull Uri uri) {
        statusText.setText("Validating and importing file…");
        importBtn.setEnabled(false);
        TessDataManager.importFromUri(this, uri, new TessDataManager.OperationCallback() {
            @Override
            public void onSuccess() {
                importBtn.setEnabled(true);
                Toast.makeText(OcrManagerActivity.this, "Tesseract OCR data installed", Toast.LENGTH_SHORT).show();
                refreshUi();
            }

            @Override
            public void onError(@NonNull String message) {
                importBtn.setEnabled(true);
                Toast.makeText(OcrManagerActivity.this, message, Toast.LENGTH_LONG).show();
                refreshUi();
            }
        });
    }

    private void refreshUi() {
        if (activeDownload != null) {
            return;
        }
        importBtn.setEnabled(true);
        boolean installed = TessDataManager.isInstalled(this);
        if (installed) {
            String size = TessDataManager.getInstalledSizeLabel(this);
            setPillStyle("Installed",
                    com.google.android.material.R.attr.colorPrimaryContainer,
                    com.google.android.material.R.attr.colorOnPrimaryContainer);
            statusText.setText("Ready (" + size + ") · Shared across signed Miqu apps.");
            actionBtn.setText("Remove language data");
            actionBtn.setIconResource(R.drawable.ic_delete_24);
            int errBg = MaterialColors.getColor(actionBtn, com.google.android.material.R.attr.colorErrorContainer);
            int errFg = MaterialColors.getColor(actionBtn, com.google.android.material.R.attr.colorOnErrorContainer);
            actionBtn.setBackgroundTintList(ColorStateList.valueOf(errBg));
            actionBtn.setTextColor(errFg);
            actionBtn.setIconTint(ColorStateList.valueOf(errFg));
            importBtn.setText("Replace with local .traineddata file");
        } else {
            int neutralBg = MaterialColors.getColor(statePill, com.google.android.material.R.attr.colorSurfaceContainerHigh);
            int neutralFg = MaterialColors.getColor(statePill, com.google.android.material.R.attr.colorOnSurfaceVariant);
            statePill.setText("Not installed");
            statePill.setBackgroundTintList(ColorStateList.valueOf(neutralBg));
            statePill.setTextColor(neutralFg);
            statusText.setText("Download eng.traineddata (~4.1 MB) or import a local file to enable offline OCR.");
            actionBtn.setText("Download eng.traineddata");
            actionBtn.setIconResource(R.drawable.ic_download_24);
            int priBg = MaterialColors.getColor(actionBtn, androidx.appcompat.R.attr.colorPrimary);
            int priFg = MaterialColors.getColor(actionBtn, com.google.android.material.R.attr.colorOnPrimary);
            actionBtn.setBackgroundTintList(ColorStateList.valueOf(priBg));
            actionBtn.setTextColor(priFg);
            actionBtn.setIconTint(ColorStateList.valueOf(priFg));
            importBtn.setText("Import local .traineddata file");
        }
    }

    private void setPillStyle(String text, int bgAttr, int fgAttr) {
        statePill.setText(text);
        statePill.setBackgroundTintList(ColorStateList.valueOf(MaterialColors.getColor(statePill, bgAttr)));
        statePill.setTextColor(MaterialColors.getColor(statePill, fgAttr));
    }
}
