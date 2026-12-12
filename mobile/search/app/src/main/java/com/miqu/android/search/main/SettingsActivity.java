package com.miqu.android.search.main;

import android.os.Bundle;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.transition.MaterialSharedAxis;
import com.miqu.android.search.EdgeToEdgeHelper;
import com.miqu.android.search.R;

/**
 * Hosts {@link SettingsFragment} with pure Material 3 multi-screen navigation.
 */
public class SettingsActivity extends AppCompatActivity {

    public static final String EXTRA_SECTION = "settings_section";
    public static final String SECTION_SEARCH = "search";
    public static final String SECTION_WEB_SEARCH = "web_search";
    public static final String SECTION_AI = "ai";
    public static final String SECTION_TRANSLATE = "translate";
    public static final String SECTION_DEFINE = "define";
    public static final String SECTION_LENS = "lens";
    public static final String SECTION_NEWS = "news";
    public static final String SECTION_ASSISTANT = "assistant";
    public static final String SECTION_PERMISSIONS = "permissions";
    public static final String SECTION_LOCATION = "location";

    private MaterialToolbar toolbar;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        EdgeToEdgeHelper.applyToolbarScreen(
                this,
                findViewById(R.id.main),
                findViewById(R.id.app_bar),
                findViewById(R.id.settings_container),
                null
        );

        toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());

        getSupportFragmentManager().addOnBackStackChangedListener(this::updateToolbarTitle);

        if (savedInstanceState == null) {
            SettingsFragment fragment = createSectionFragment(
                    getIntent() != null ? getIntent().getStringExtra(EXTRA_SECTION) : null);
            getSupportFragmentManager()
                    .beginTransaction()
                    .replace(R.id.settings_container, fragment)
                    .commit();
        }
        updateToolbarTitle();
    }

    /**
     * Navigates to a settings sub-screen using a Material shared-axis X transition.
     */
    public void openSection(@Nullable String section) {
        SettingsFragment next = createSectionFragment(section);
        Fragment current = getSupportFragmentManager().findFragmentById(R.id.settings_container);
        if (current != null) {
            current.setExitTransition(new MaterialSharedAxis(MaterialSharedAxis.X, true));
            current.setReenterTransition(new MaterialSharedAxis(MaterialSharedAxis.X, false));
        }
        next.setEnterTransition(new MaterialSharedAxis(MaterialSharedAxis.X, true));
        next.setReturnTransition(new MaterialSharedAxis(MaterialSharedAxis.X, false));
        getSupportFragmentManager()
                .beginTransaction()
                .setReorderingAllowed(true)
                .replace(R.id.settings_container, next)
                .addToBackStack(null)
                .commit();
    }

    private static SettingsFragment createSectionFragment(@Nullable String section) {
        SettingsFragment fragment = new SettingsFragment();
        if (section != null) {
            Bundle args = new Bundle();
            args.putString(EXTRA_SECTION, section);
            fragment.setArguments(args);
        }
        return fragment;
    }

    private void updateToolbarTitle() {
        if (toolbar == null) {
            return;
        }
        Fragment current = getSupportFragmentManager().findFragmentById(R.id.settings_container);
        String section = null;
        if (current != null && current.getArguments() != null) {
            section = current.getArguments().getString(EXTRA_SECTION);
        } else if (getSupportFragmentManager().getBackStackEntryCount() == 0 && getIntent() != null) {
            section = getIntent().getStringExtra(EXTRA_SECTION);
        }
        toolbar.setTitle(titleForSection(section));
    }

    private static String titleForSection(@Nullable String section) {
        if (SECTION_SEARCH.equals(section)) return "Search & Indexing";
        if (SECTION_WEB_SEARCH.equals(section)) return "Web Search";
        if (SECTION_AI.equals(section)) return "AI Provider";
        if (SECTION_TRANSLATE.equals(section)) return "Translation";
        if (SECTION_DEFINE.equals(section)) return "Definition Settings";
        if (SECTION_LENS.equals(section)) return "Lens Settings";
        if (SECTION_NEWS.equals(section)) return "News Settings";
        if (SECTION_ASSISTANT.equals(section)) return "Assistant & Headset";
        if (SECTION_PERMISSIONS.equals(section)) return "Permissions";
        if (SECTION_LOCATION.equals(section)) return "Location & Sun Times";
        return "Settings";
    }
}
