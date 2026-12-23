package com.miqu.android.search.about;

import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.MenuItem;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.annotation.AttrRes;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.divider.MaterialDivider;
import com.miqu.android.search.R;
import com.miqu.android.search.assistant.VoicePlateActivity;

/**
 * Documents Assistant voice/text commands, pure Search capabilities, and Lens/text tools.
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
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_commands_features);

        View appBarLayout = findViewById(R.id.appBarLayout);
        View scrollView = findViewById(R.id.scrollView);

        ViewCompat.setOnApplyWindowInsetsListener(appBarLayout, (v, insets) -> {
            Insets statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars());
            v.setPadding(v.getPaddingLeft(), statusBars.top, v.getPaddingRight(), v.getPaddingBottom());
            return insets;
        });

        ViewCompat.setOnApplyWindowInsetsListener(scrollView, (v, insets) -> {
            Insets navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars());
            int pad = dp(16);
            v.setPadding(pad, dp(8), pad, pad + navBars.bottom);
            return insets;
        });

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setHomeButtonEnabled(true);
        }

        LinearLayout container = findViewById(R.id.contentContainer);
        addHeroCard(container);

        addSection(container, "Assistant Commands", new DocItem[]{
                new DocItem("Phone Calls",
                        "call <name or number>",
                        "Dials a phone number or looks up a contact by name. Requires Phone & Contacts permissions."),
                new DocItem("WhatsApp Message",
                        "send whatsapp message to <name or number> saying <text>",
                        "Also works as: message <name> on whatsapp saying <text>. Resolves contact names automatically."),
                new DocItem("Flashlight / Torch",
                        "turn on flashlight  •  torch off",
                        "Toggles the device camera flash on or off."),
                new DocItem("Dictionary & Synonyms",
                        "define <word>  •  synonym of <word>",
                        "Fetches definitions, examples, and synonyms. Also supports: meaning of <word>."),
                new DocItem("Translate",
                        "translate <text>  •  translate <text> to <lang>",
                        "Translates text using your configured Translation Settings (or an optional 2-letter target code like es, fr, hi)."),
                new DocItem("Sunrise & Sunset Times",
                        "sunrise  •  sunset",
                        "Calculates today's sun times from Location & Sun Times in Settings."),
                new DocItem("Play Media",
                        "play <title>  •  play video <title>  •  play music <title>",
                        "When Miqu Watch is installed, handles both music and video headlessly using Watch's active pipe mode (Good Citizen, Moderate, or Nerdy). Shows a loading indicator until Watch replies \"Playing …\" or reports an error. Falls back to YouTube or YouTube Music if Watch isn't installed."),
                new DocItem("Launch Apps",
                        "<app name>",
                        "Type an installed app's name to open it directly."),
                new DocItem("Voice & Car Mode",
                        "voice on / off  •  car mode on / off",
                        "Controls spoken TTS responses and Android car mode."),
                new DocItem("Local AI (Ollama) & Termux",
                        "dolphin @<model> <prompt>  •  termux-<script>-<arg>",
                        "Streams from local Ollama (default: tinydolphin), runs ~/search scripts, or type clear to reset chat."),
                new DocItem("General AI Fallback",
                        "<any other question>",
                        "Unmatched queries are answered by the configured AI assistant.")
        });

        addSection(container, "Search Bar", new DocItem[]{
                new DocItem("Local Unified Search",
                        "Apps, Contacts, Messages, Files",
                        "Filter results with the chips below the search bar."),
                new DocItem("Quick Dial & Math",
                        "9876543210  •  25*4+10",
                        "Typing digits offers quick calling; arithmetic expressions evaluate inline."),
                new DocItem("Web Search",
                        "<any query>",
                        "Press search to open results in your chosen search engine.")
        });

        addSection(container, "Lens & Text Selection", new DocItem[]{
                new DocItem("Visual OCR (Lens)",
                        "Camera or Gallery image",
                        "Extracts text on-device with Tesseract OCR for copying, translating, or AI queries."),
                new DocItem("Text Selection Actions",
                        "Define  •  Synonyms  •  Translate  •  AiProcess",
                        "Select text in any Android app to route directly into Assistant UI (or replace editable text inline with AiProcess).")
        });

        addSection(container, "Miqu Ecosystem & Assistant UI", new DocItem[]{
                new DocItem("Headless Watch Playback & Feedback",
                        "Search Assistant → Watch NativePlaybackService",
                        "Playback runs covertly without opening Watch's UI (even with screen off) and strictly respects Watch's configured pipe mode. When Watch starts playback or fails, it reports status back directly into the Assistant chat."),
                new DocItem("Replacing Current Playback",
                        "play <new song or video>",
                        "Sending another play request while something is already playing cancels any pending search, replaces the active track cleanly across IFrame and ExoPlayer modes, and keeps the current notification until the new track starts."),
                new DocItem("Quick Bar to Full Height",
                        "Search / Translate pill → Full Assistant",
                        "The initial floating pill lets you launch Search or Translate screen text. Moving past it opens the Assistant straight into full height with no intermediate sheet states. Dismissing while waiting leaves no persisted history.")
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
        title.setText("Keep Search simple. Let Assistant act.");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(resolveAttrColor(com.google.android.material.R.attr.colorOnPrimaryContainer));
        inner.addView(title);

        TextView body = new TextView(this);
        body.setText("Search stays focused on apps, contacts, files, messages, and the web. Open Assistant for voice/text actions, device controls, and AI.");
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        body.setTextColor(resolveAttrColor(com.google.android.material.R.attr.colorOnPrimaryContainer));
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bodyLp.topMargin = dp(6);
        body.setLayoutParams(bodyLp);
        inner.addView(body);

        MaterialButton btn = new MaterialButton(this);
        btn.setText("Open Assistant");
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

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}
