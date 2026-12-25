package com.miqu.android.thalamus.about;

import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.MenuItem;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.AttrRes;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.divider.MaterialDivider;
import com.miqu.android.thalamus.R;
import com.miqu.android.thalamus.assistant.VoicePlateActivity;
import com.miqu.android.thalamus.core.EdgeToEdgeHelper;

/**
 * Documents Assistant voice/text commands, local search capabilities, and Lens/text tools.
 */
public class CommandsFeaturesActivity extends AppCompatActivity {

    private static final class DocItem {
        final String title;
        final String syntax;
        final String description;

        DocItem(String title, String syntax, String description) {
            this.title = title;
            this.syntax = syntax;
            this.description = description;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_commands_features);
        EdgeToEdgeHelper.applyToolbarScreen(
                this,
                findViewById(R.id.root),
                findViewById(R.id.appBarLayout),
                findViewById(R.id.scrollView),
                null
        );

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setHomeButtonEnabled(true);
        }

        LinearLayout container = findViewById(R.id.contentContainer);
        addHeroCard(container);
        populateSections(container);
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void populateSections(LinearLayout container) {
        addSection(container, "Thalamus Commands", new DocItem[]{
                new DocItem("Web Search",
                        "search <query>",
                        "Opens search results in your configured browser or custom search URL."),
                new DocItem("Phone Calls",
                        "call <name or number>",
                        "Dials a phone number or looks up a contact by name. Requires Phone & Contacts permissions."),
                new DocItem("WhatsApp Message",
                        "whatsapp <name or number> <message>",
                        "Opens WhatsApp with a pre-filled message. Resolves contact names automatically."),
                new DocItem("Flashlight / Torch",
                        "torch on  •  torch off",
                        "Toggles the device camera flash on or off."),
                new DocItem("Dictionary & Synonyms",
                        "define <word>  •  synonyms <word>",
                        "Fetches definitions, examples, or synonyms."),
                new DocItem("Translate",
                        "translate <text>  •  translate <text> to <lang>",
                        "Translates text using your configured Translation Settings (or a target language name like french, hindi, or 2-letter code)."),
                new DocItem("OCR",
                        "ocr",
                        "Extracts text from an attached image using offline Tesseract OCR. On assist captures, checks AssistStructure text first and falls back to OCR automatically."),
                new DocItem("Sunrise & Sunset Times",
                        "sunrise  •  sunset",
                        "Calculates today's sun times from Location & Sun Times in Settings."),
                new DocItem("News Briefing",
                        "news",
                        "Requests your briefing from Miqu News when installed."),
                new DocItem("Play Media",
                        "play <title>",
                        "When Watch is installed, handles playback headlessly using Watch's active pipe mode. Shows a loading indicator until Watch replies or reports an error. Falls back to YouTube or YouTube Music if Watch isn't installed."),
                new DocItem("Launch Apps",
                        "open <app name>  •  <exact app name>",
                        "Launches an installed app by its exact display label."),
                new DocItem("Voice & Car Mode",
                        "voice on / voice off  •  car mode on / car mode off",
                        "Controls spoken TTS responses and Android car mode."),
                new DocItem("Clear Chat",
                        "clear chat",
                        "Clears the current conversation."),
                new DocItem("Local AI (Ollama) & Termux",
                        "dolphin <prompt>  •  termux-<script>-<arg>",
                        "Streams from local Ollama (supports @<model> <prompt>) or runs scripts from your configured Termux folder."),
                new DocItem("Cloud AI",
                        "<any other text>",
                        "Anything that does not match a strict command goes straight to your configured AI provider.")
        });

        addSection(container, "Local Search & Quick Tools", new DocItem[]{
                new DocItem("Tool Suggestion Strip",
                        "Tap any tool chip",
                        "Reorders matching tools to the front as you type. Tapping a tool inserts its exact command prefix into the input box."),
                new DocItem("Local Unified Search",
                        "Apps, Contacts, Messages, Files",
                        "Typing automatically surfaces live device suggestions; filter by chip or customize categories in Settings → Search."),
                new DocItem("Quick Dial & Math",
                        "9876543210  •  25*4+10",
                        "Typing digits offers quick calling; arithmetic expressions evaluate inline.")
        });

        addSection(container, "Vision, Screen & Text Selection", new DocItem[]{
                new DocItem("Visual OCR & Circle-to-Select",
                        "Attach image + send \"ocr\"  •  Share an image  •  Circle on screen",
                        "Extracts text on-device with Tesseract OCR. On assist captures, AssistStructure text is checked first and falls back to cropped OCR automatically."),
                new DocItem("Text Selection Actions",
                        "Define  •  Synonyms  •  Translate  •  Ask Thalamus",
                        "Select text in any Android app to route directly into Thalamus (or replace editable text inline).")
        });

        addSection(container, "Miqu Ecosystem & Voice Plate", new DocItem[]{
                new DocItem("Headless Watch Playback & Feedback",
                        "Thalamus → Watch NativePlaybackService",
                        "Playback runs covertly without opening Watch's UI (even with screen off) and strictly respects Watch's configured pipe mode. When Watch starts playback or fails, it reports status back directly into Thalamus."),
                new DocItem("Replacing Current Playback",
                        "play <new song or video>",
                        "Sending another play request while something is already playing cancels any pending search, replaces the active track cleanly across IFrame and ExoPlayer modes, and keeps the current notification until the new track starts."),
                new DocItem("Quick Bar to Full Height",
                        "Search / Translate pill → Full Thalamus",
                        "The initial floating pill lets you open Thalamus or translate screen text in place. Moving past it opens straight into full height with no intermediate sheet states. Dismissing while waiting leaves no persisted history.")
        });
    }

    private void addHeroCard(LinearLayout container) {
        MaterialCardView card = new MaterialCardView(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(20);
        card.setLayoutParams(lp);
        card.setCardBackgroundColor(resolveAttrColor(com.google.android.material.R.attr.colorPrimaryContainer));
        card.setRadius(dp(24));
        card.setCardElevation(0);
        card.setStrokeWidth(0);

        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setPadding(dp(20), dp(20), dp(20), dp(20));

        TextView title = new TextView(this);
        title.setText("Thalamus — One hub, every signal.");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(resolveAttrColor(com.google.android.material.R.attr.colorOnPrimaryContainer));
        inner.addView(title);

        TextView body = new TextView(this);
        body.setText("Search apps, contacts, files, and messages, run quick tools like OCR and Translate, ask AI, or dispatch actions across the Miqu ecosystem — all from one calm interface.");
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        body.setTextColor(resolveAttrColor(com.google.android.material.R.attr.colorOnPrimaryContainer));
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bodyLp.topMargin = dp(6);
        body.setLayoutParams(bodyLp);
        inner.addView(body);

        MaterialButton btn = new MaterialButton(this);
        btn.setText("Open Thalamus");
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        btnLp.topMargin = dp(14);
        btn.setLayoutParams(btnLp);
        btn.setOnClickListener(v -> startActivity(new Intent(this, VoicePlateActivity.class)));
        inner.addView(btn);

        card.addView(inner);
        container.addView(card);
    }

    private void addSection(LinearLayout container, String heading, DocItem[] items) {
        TextView header = new TextView(this);
        header.setText(heading);
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        header.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        header.setLetterSpacing(0.03f);
        header.setTextColor(resolveAttrColor(androidx.appcompat.R.attr.colorPrimary));
        LinearLayout.LayoutParams headerLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        headerLp.setMarginStart(dp(8));
        headerLp.bottomMargin = dp(8);
        header.setLayoutParams(headerLp);
        container.addView(header);

        MaterialCardView card = new MaterialCardView(this);
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cardLp.bottomMargin = dp(20);
        card.setLayoutParams(cardLp);
        card.setCardBackgroundColor(resolveAttrColor(com.google.android.material.R.attr.colorSurfaceContainerLow));
        card.setRadius(dp(24));
        card.setCardElevation(0);
        card.setStrokeWidth(0);

        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);

        for (int i = 0; i < items.length; i++) {
            list.addView(buildItemRow(items[i]));
            if (i < items.length - 1) {
                MaterialDivider divider = new MaterialDivider(this);
                divider.setDividerInsetStart(dp(16));
                divider.setDividerInsetEnd(dp(16));
                list.addView(divider);
            }
        }

        card.addView(list);
        container.addView(card);
    }

    private View buildItemRow(DocItem item) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(16), dp(14), dp(16), dp(14));

        TextView title = new TextView(this);
        title.setText(item.title);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setTextColor(resolveAttrColor(com.google.android.material.R.attr.colorOnSurface));
        row.addView(title);

        TextView syntax = new TextView(this);
        syntax.setText(item.syntax);
        syntax.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        syntax.setTypeface(Typeface.MONOSPACE);
        syntax.setTextColor(resolveAttrColor(androidx.appcompat.R.attr.colorPrimary));
        LinearLayout.LayoutParams synLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        synLp.topMargin = dp(4);
        syntax.setLayoutParams(synLp);
        row.addView(syntax);

        TextView desc = new TextView(this);
        desc.setText(item.description);
        desc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        desc.setTextColor(resolveAttrColor(com.google.android.material.R.attr.colorOnSurfaceVariant));
        LinearLayout.LayoutParams descLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        descLp.topMargin = dp(4);
        desc.setLayoutParams(descLp);
        row.addView(desc);

        return row;
    }

    private int resolveAttrColor(@AttrRes int attr) {
        TypedValue tv = new TypedValue();
        getTheme().resolveAttribute(attr, tv, true);
        return tv.data;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
