package com.anis.android.search.textprocessors.define;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;

import com.anis.android.search.R;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textview.MaterialTextView;

public class Define extends AppCompatActivity {
    private TextInputEditText inputET;
    private MaterialTextView responseTv;
    private CharSequence text;
    private LinearProgressIndicator progressIndicator;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_define);
        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        inputET = findViewById(R.id.inputET);
        inputET.setOnEditorActionListener((TextView v, int actionId, KeyEvent event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO) {
                progressIndicator.setVisibility(View.VISIBLE);
                if (inputET.getText()!= null){
                    getDefinition(inputET.getText().toString());
                    inputET.setText("");
                }

            }
            return true;
        });
        responseTv = findViewById(R.id.response_tv);
        progressIndicator = findViewById(R.id.progress_bar);
        responseTv.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                if (responseTv.getText() !=null){
                    copyToClipboard(responseTv.getText().toString());
                }
                return true;
            }
        });



        text = getIntent().getStringExtra(Intent.EXTRA_PROCESS_TEXT);
        if (text != null && text.length() > 0) {
            inputET.setText(text.toString());
            getDefinition(text.toString());
        }
    }

    private void copyToClipboard(String message) {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            ClipData clip = ClipData.newPlainText("Message", message);
            clipboard.setPrimaryClip(clip);
        }
    }

    private void getDefinition(String text) {
        progressIndicator.setVisibility(View.VISIBLE);
        DictionaryApiClient client = new DictionaryApiClient();
        client.fetchFullData(text, new DictionaryApiClient.DictionaryApiCallback() {
            @Override
            public void onSuccess(String result) {
                runOnUiThread(() -> {

                    progressIndicator.setVisibility(View.GONE);
                    responseTv.setText(result);
                });

            }

            @Override
            public void onFailure(String errorMessage) {
                progressIndicator.setVisibility(View.GONE);
                runOnUiThread(() ->  responseTv.setText(errorMessage));
            }
        });

    }
}
