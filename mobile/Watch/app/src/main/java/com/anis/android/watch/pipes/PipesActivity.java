package com.anis.android.watch.pipes;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.preference.PreferenceManager;

import com.anis.android.watch.R;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;

/**
 * Interactive documentation screen explaining Watch's playback pipes,
 * their network footprint, UI visibility trade-offs, and Shorts behavior.
 */
public class PipesActivity extends AppCompatActivity {

    private SharedPreferences prefs;
    private LinearLayout pipesContainer;
    private TextView textActivePipePill;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_pipes);

        prefs = PreferenceManager.getDefaultSharedPreferences(this);
        pipesContainer = findViewById(R.id.pipesContainer);
        textActivePipePill = findViewById(R.id.textActivePipePill);

        applyEdgeToEdgeInsets();
        setupToolbar();
        renderPipeDocumentation();
    }

    @Override
    protected void onResume() {
        super.onResume();
        renderPipeDocumentation();
    }

    private void applyEdgeToEdgeInsets() {
        View appBarLayout = findViewById(R.id.appBarLayout);
        View scrollView = findViewById(R.id.scrollView);

        ViewCompat.setOnApplyWindowInsetsListener(appBarLayout, (v, insets) -> {
            Insets statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars());
            v.setPadding(v.getPaddingLeft(), statusBars.top, v.getPaddingRight(), v.getPaddingBottom());
            return insets;
        });

        ViewCompat.setOnApplyWindowInsetsListener(scrollView, (v, insets) -> {
            Insets navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars());
            int pad = Math.round(16 * getResources().getDisplayMetrics().density);
            v.setPadding(pad, pad, pad, pad + navBars.bottom);
            return insets;
        });
    }

    private void setupToolbar() {
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setHomeButtonEnabled(true);
        }
    }

    private void renderPipeDocumentation() {
        if (pipesContainer == null) return;
        PipeMode activeMode = PipeRegistry.resolveMode(prefs);
        if (textActivePipePill != null) {
            textActivePipePill.setText("Active: " + activeMode.getPickerLabel());
        }

        pipesContainer.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(this);
        for (PipeMode mode : PipeMode.allInOrder()) {
            View cardRoot = inflater.inflate(R.layout.item_pipe_doc_card, pipesContainer, false);
            bindPipeCard(cardRoot, mode, mode == activeMode);
            pipesContainer.addView(cardRoot);
        }
    }

    private void bindPipeCard(@NonNull View cardRoot, @NonNull PipeMode mode, boolean isActive) {
        MaterialCardView card = cardRoot.findViewById(R.id.pipeCard);
        MaterialCardView badgeCard = cardRoot.findViewById(R.id.badgeCard);
        TextView titleTv = cardRoot.findViewById(R.id.textPipeTitle);
        TextView badgeTv = cardRoot.findViewById(R.id.textPipeBadge);
        TextView headlineTv = cardRoot.findViewById(R.id.textPipeHeadline);
        TextView overviewTv = cardRoot.findViewById(R.id.textPipeOverview);
        TextView flowTv = cardRoot.findViewById(R.id.textPipeFlow);
        TextView networkTv = cardRoot.findViewById(R.id.textPipeNetwork);
        TextView uiTv = cardRoot.findViewById(R.id.textPipeUi);
        TextView shortsTv = cardRoot.findViewById(R.id.textPipeShorts);
        TextView bestForTv = cardRoot.findViewById(R.id.textPipeBestFor);
        MaterialButton selectBtn = cardRoot.findViewById(R.id.btnSelectPipe);

        titleTv.setText(mode.getShortTitle());
        badgeTv.setText(isActive ? "Active" : mode.getBadgeText());
        headlineTv.setText(mode.getHeadlineSummary());
        overviewTv.setText(mode.getOverview());
        flowTv.setText(mode.getPipelineFlow());
        networkTv.setText(mode.getNetworkFootprint());
        uiTv.setText(mode.getUiVisibilityNotes());
        shortsTv.setText(mode.getShortsBehavior());
        bestForTv.setText(mode.getBestFor());

        int strokeColor = MaterialColors.getColor(
                card,
                isActive ? androidx.appcompat.R.attr.colorPrimary
                        : com.google.android.material.R.attr.colorOutlineVariant
        );
        int strokeWidthPx = Math.round((isActive ? 2f : 1f) * getResources().getDisplayMetrics().density);
        card.setStrokeColor(strokeColor);
        card.setStrokeWidth(strokeWidthPx);

        int badgeBg = MaterialColors.getColor(
                badgeCard,
                isActive ? com.google.android.material.R.attr.colorPrimaryContainer
                        : com.google.android.material.R.attr.colorSecondaryContainer
        );
        int badgeFg = MaterialColors.getColor(
                badgeTv,
                isActive ? com.google.android.material.R.attr.colorOnPrimaryContainer
                        : com.google.android.material.R.attr.colorOnSecondaryContainer
        );
        badgeCard.setCardBackgroundColor(badgeBg);
        badgeTv.setTextColor(badgeFg);

        selectBtn.setEnabled(!isActive);
        selectBtn.setText(isActive ? "Selected" : "Use " + mode.getShortTitle());
        selectBtn.setOnClickListener(v -> {
            prefs.edit().putString(PipeRegistry.PREF_KEY_PIPE_ALGORITHM, mode.getPrefValue()).apply();
            renderPipeDocumentation();
            Toast.makeText(this, "Switched pipe to " + mode.getShortTitle(), Toast.LENGTH_SHORT).show();
        });
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            getOnBackPressedDispatcher().onBackPressed();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}
