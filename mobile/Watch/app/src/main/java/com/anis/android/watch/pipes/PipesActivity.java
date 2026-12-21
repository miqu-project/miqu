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
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;

/**
 * Unified screen for selecting Watch's active playback pipe and explaining
 * each pipe's network footprint, UI visibility trade-offs, and Shorts behavior.
 */
public class PipesActivity extends AppCompatActivity {

    private SharedPreferences prefs;
    private LinearLayout pipesContainer;
    private TextView textActivePipePill;
    private TextView textActivePipeSummary;
    private MaterialButtonToggleGroup togglePipeMode;
    private boolean updatingToggle;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_pipes);

        prefs = PreferenceManager.getDefaultSharedPreferences(this);
        pipesContainer = findViewById(R.id.pipesContainer);
        textActivePipePill = findViewById(R.id.textActivePipePill);
        textActivePipeSummary = findViewById(R.id.textActivePipeSummary);
        togglePipeMode = findViewById(R.id.togglePipeMode);

        applyEdgeToEdgeInsets();
        setupToolbar();
        setupPipeToggle();
        renderPipeDocumentation();
    }

    @Override
    protected void onResume() {
        super.onResume();
        renderPipeDocumentation();
    }

    private void setupPipeToggle() {
        if (togglePipeMode == null) return;
        togglePipeMode.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked || updatingToggle) return;
            PipeMode selectedMode = PipeMode.GOOD_CITIZEN;
            if (checkedId == R.id.btnPipeModerate) {
                selectedMode = PipeMode.MODERATE_IFRAME;
            } else if (checkedId == R.id.btnPipeNerdy) {
                selectedMode = PipeMode.NERDY_EXOPLAYER;
            }
            PipeMode currentMode = PipeRegistry.resolveMode(prefs);
            if (selectedMode == currentMode) return;
            prefs.edit().putString(PipeRegistry.PREF_KEY_PIPE_ALGORITHM, selectedMode.getPrefValue()).apply();
            renderPipeDocumentation();
            Toast.makeText(this, "Switched pipe to " + selectedMode.getShortTitle(), Toast.LENGTH_SHORT).show();
        });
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
        if (textActivePipeSummary != null) {
            textActivePipeSummary.setText(activeMode.getPickerLabel());
        }
        if (togglePipeMode != null) {
            updatingToggle = true;
            int checkedId = R.id.btnPipeGoodCitizen;
            if (activeMode == PipeMode.MODERATE_IFRAME) {
                checkedId = R.id.btnPipeModerate;
            } else if (activeMode == PipeMode.NERDY_EXOPLAYER) {
                checkedId = R.id.btnPipeNerdy;
            }
            if (togglePipeMode.getCheckedButtonId() != checkedId) {
                togglePipeMode.check(checkedId);
            }
            updatingToggle = false;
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
