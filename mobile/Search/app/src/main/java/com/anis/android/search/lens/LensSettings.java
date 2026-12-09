package com.anis.android.search.lens;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.anis.android.search.R;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.textview.MaterialTextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

public class LensSettings extends AppCompatActivity {
    private MaterialButton importTesseractDataButton;
    private static final String SETTINGS_PREFS_NAME = "SettingsPrefs";
    private MaterialTextView tesseractStatus;
    private ActivityResultLauncher<Intent> tesseractfilePickerLauncher;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_lens_settings);
        findView();
        initializeNeedFulls();
        updateDatabaseStatus();
    }
    private boolean tessDataExists() {
        String langDataPath = getFilesDir() + "/tesseract/";
        File languageFile = new File(langDataPath, "tessdata/eng.traineddata");
        return languageFile.exists();
    }

    public void updateDatabaseStatus() {
        if (tessDataExists()) {
            tesseractStatus.setText("Setup: Complete");
        } else {
            tesseractStatus.setText("Import status: Pending");
        }
    }


    private void initializeNeedFulls() {
        tesseractfilePickerLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == RESULT_OK) {
                        Intent data = result.getData();
                        if (data != null) {
                            Uri uri = data.getData(); // Get the URI of the selected file
                            if (uri != null) {
                                copyTesseractFileToAppDirectory(uri); // Copy the file
                            }
                        }
                    }
                }
        );

    }

    private void copyTesseractFileToAppDirectory(Uri uri) {
        File dir = new File(getFilesDir() + "/tesseract/tessdata/");

        // Ensure the directory exists
        if (!dir.exists()) {
            dir.mkdirs();
        }

        String outFilePath = dir + "/eng.traineddata"; // Change this as needed
        File outFile = new File(outFilePath);

        try (InputStream inputStream = getContentResolver().openInputStream(uri);
             OutputStream outputStream = new FileOutputStream(outFile)) {

            byte[] buffer = new byte[1024];
            int read;
            while ((read = inputStream.read(buffer)) != -1) {
                outputStream.write(buffer, 0, read);
            }

            Toast.makeText(this, "File copied successfully", Toast.LENGTH_SHORT).show();
        } catch (IOException e) {
            e.printStackTrace();
            Toast.makeText(this, "File copy error", Toast.LENGTH_SHORT).show();
        }
        updateDatabaseStatus();
    }

    private void findView() {
        importTesseractDataButton = findViewById(R.id.import_tess_data);
        tesseractStatus = findViewById(R.id.tesseract_status);
        importTesseractDataButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.setType("*/*"); // You can specify a specific type if needed
                intent.addCategory(Intent.CATEGORY_OPENABLE);

                // Launch the activity for result
                tesseractfilePickerLauncher.launch(Intent.createChooser(intent, "Select Tesseract Data File"));
            }
        });

    }
}