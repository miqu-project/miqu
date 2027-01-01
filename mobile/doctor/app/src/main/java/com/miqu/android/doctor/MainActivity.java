package com.miqu.android.doctor;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.Insets;
import androidx.core.view.GravityCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.navigation.NavController;
import androidx.navigation.fragment.NavHostFragment;
import androidx.navigation.ui.AppBarConfiguration;
import androidx.navigation.ui.NavigationUI;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.search.SearchView;
import com.miqu.android.doctor.data.NoteEntity;
import com.miqu.android.doctor.data.NotesDatabaseHelper;
import com.miqu.android.doctor.data.OpdDatabaseHelper;
import com.miqu.android.doctor.data.OpdPatientEntity;
import com.miqu.android.doctor.data.OpdPatientSummary;
import com.miqu.android.doctor.databinding.ActivityMainBinding;
import com.miqu.android.doctor.ui.notes.NoteEditorActivity;
import com.miqu.android.doctor.ui.opd.OpdPatientDetailActivity;
import com.miqu.android.doctor.ui.search.UnifiedSearchAdapter;
import com.miqu.android.doctor.ui.search.UnifiedSearchAdapter.SearchHit;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class MainActivity extends AppCompatActivity {

    private ActivityMainBinding binding;
    private final Handler searchHandler = new Handler(Looper.getMainLooper());
    private Runnable searchRunnable;
    private UnifiedSearchAdapter searchAdapter;
    private OnBackPressedCallback backCallback;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        final int baseSearchMargin = Math.round(8 * getResources().getDisplayMetrics().density);
        final int scrimFadePx = Math.round(14 * getResources().getDisplayMetrics().density);
        final int surfaceColor = MaterialColors.getColor(
                binding.statusBarScrim, com.google.android.material.R.attr.colorSurface, Color.BLACK);
        int topAlpha = ColorUtils.setAlphaComponent(surfaceColor, 220);
        int midAlpha = ColorUtils.setAlphaComponent(surfaceColor, 140);
        binding.statusBarScrim.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{topAlpha, midAlpha, Color.TRANSPARENT}
        ));

        ViewCompat.setOnApplyWindowInsetsListener(binding.coordinator, (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, 0, systemBars.right, 0);

            ViewGroup.LayoutParams scrimLp = binding.statusBarScrim.getLayoutParams();
            scrimLp.height = systemBars.top + scrimFadePx;
            binding.statusBarScrim.setLayoutParams(scrimLp);

            if (binding.searchBarContainer.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams lp =
                        (ViewGroup.MarginLayoutParams) binding.searchBarContainer.getLayoutParams();
                lp.topMargin = baseSearchMargin + systemBars.top;
                binding.searchBarContainer.setLayoutParams(lp);
            }

            binding.topToolbar.setPadding(
                    binding.topToolbar.getPaddingLeft(),
                    systemBars.top,
                    binding.topToolbar.getPaddingRight(),
                    binding.topToolbar.getPaddingBottom());

            binding.bottomNavContainer.setPadding(
                    binding.bottomNavContainer.getPaddingLeft(),
                    binding.bottomNavContainer.getPaddingTop(),
                    binding.bottomNavContainer.getPaddingRight(),
                    systemBars.bottom + Math.round(12 * getResources().getDisplayMetrics().density));
            return insets;
        });

        NavHostFragment navHostFragment = (NavHostFragment)
                getSupportFragmentManager().findFragmentById(R.id.navHostFragment);
        if (navHostFragment != null) {
            NavController navController = navHostFragment.getNavController();
            Set<Integer> topLevelDestinations = new HashSet<>(
                    Arrays.asList(R.id.nav_calculators, R.id.nav_notes, R.id.nav_opd, R.id.nav_more));
            AppBarConfiguration appBarConfiguration =
                    new AppBarConfiguration.Builder(topLevelDestinations).build();

            NavigationUI.setupWithNavController(binding.topToolbar, navController, appBarConfiguration);
            setupFloatingNav(navController);
            setupSearch(navController);

            navController.addOnDestinationChangedListener((controller, destination, arguments) -> {
                if (topLevelDestinations.contains(destination.getId())) {
                    binding.searchBarContainer.setVisibility(View.VISIBLE);
                    binding.topToolbar.setVisibility(View.GONE);
                    binding.appBarLayout.setBackgroundColor(Color.TRANSPARENT);
                    binding.statusBarScrim.setVisibility(View.VISIBLE);
                    binding.bottomNavContainer.setVisibility(View.VISIBLE);
                    updateFloatingNavSelection(destination.getId());
                    slideUpBottomNav();
                } else {
                    binding.searchBarContainer.setVisibility(View.GONE);
                    binding.topToolbar.setVisibility(View.VISIBLE);
                    binding.appBarLayout.setBackgroundColor(surfaceColor);
                    binding.appBarLayout.setExpanded(true, false);
                    binding.statusBarScrim.setVisibility(View.GONE);
                    binding.bottomNavContainer.setVisibility(View.GONE);
                    binding.navHostFragment.setPadding(0, 0, 0, 0);
                }
            });
        }

        setupBackHandling();
    }

    private void setupBackHandling() {
        backCallback = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                if (binding.searchView.isShowing()) {
                    binding.searchView.hide();
                    return;
                }
                updateBackCallback();
            }
        };
        getOnBackPressedDispatcher().addCallback(this, backCallback);
        updateBackCallback();
    }

    private void updateBackCallback() {
        if (backCallback == null || binding == null) return;
        backCallback.setEnabled(binding.searchView.isShowing());
    }

    private void setupFloatingNav(@NonNull NavController navController) {
        androidx.navigation.NavOptions navOptions = new androidx.navigation.NavOptions.Builder()
                .setLaunchSingleTop(true)
                .setRestoreState(true)
                .setPopUpTo(navController.getGraph().getStartDestinationId(), false, true)
                .build();

        binding.navTabCalculators.setOnClickListener(v -> navController.navigate(R.id.nav_calculators, null, navOptions));
        binding.navTabNotes.setOnClickListener(v -> navController.navigate(R.id.nav_notes, null, navOptions));
        binding.navTabOpd.setOnClickListener(v -> navController.navigate(R.id.nav_opd, null, navOptions));
        binding.navTabMore.setOnClickListener(v -> navController.navigate(R.id.nav_more, null, navOptions));
    }

    private void updateFloatingNavSelection(int destinationId) {
        int activeText = MaterialColors.getColor(
                binding.floatingNavPill, com.google.android.material.R.attr.colorOnSecondaryContainer, Color.BLACK);
        int inactiveText = MaterialColors.getColor(
                binding.floatingNavPill, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY);

        setNavTabState(binding.navTabCalculators, binding.navIconCalculators, binding.navLabelCalculators,
                destinationId == R.id.nav_calculators, activeText, inactiveText);
        setNavTabState(binding.navTabNotes, binding.navIconNotes, binding.navLabelNotes,
                destinationId == R.id.nav_notes, activeText, inactiveText);
        setNavTabState(binding.navTabOpd, binding.navIconOpd, binding.navLabelOpd,
                destinationId == R.id.nav_opd, activeText, inactiveText);
        setNavTabState(binding.navTabMore, binding.navIconMore, binding.navLabelMore,
                destinationId == R.id.nav_more, activeText, inactiveText);
    }

    private void setNavTabState(View tab, View icon, android.widget.TextView label,
                                boolean active, int activeColor, int inactiveColor) {
        tab.setBackgroundResource(active
                ? R.drawable.bg_floating_nav_item_active
                : R.drawable.bg_floating_nav_item_ripple);
        icon.setVisibility(active ? View.VISIBLE : View.GONE);
        label.setTextColor(active ? activeColor : inactiveColor);
    }

    private void slideUpBottomNav() {
        if (binding == null) return;
        ViewGroup.LayoutParams lp = binding.bottomNavContainer.getLayoutParams();
        if (lp instanceof androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams) {
            androidx.coordinatorlayout.widget.CoordinatorLayout.Behavior<?> behavior =
                    ((androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams) lp).getBehavior();
            if (behavior instanceof com.google.android.material.behavior.HideBottomViewOnScrollBehavior) {
                @SuppressWarnings("unchecked")
                com.google.android.material.behavior.HideBottomViewOnScrollBehavior<View> hideBehavior =
                        (com.google.android.material.behavior.HideBottomViewOnScrollBehavior<View>) behavior;
                hideBehavior.slideUp(binding.bottomNavContainer);
            }
        }
    }

    private void setupSearch(@NonNull NavController navController) {
        binding.searchView.setupWithSearchBar(binding.searchBar);

        searchAdapter = new UnifiedSearchAdapter(item -> item.onClick.run());
        binding.recyclerSearchResults.setLayoutManager(new LinearLayoutManager(this));
        binding.recyclerSearchResults.setAdapter(searchAdapter);

        binding.searchView.getEditText().addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                String q = s != null ? s.toString() : "";
                if (searchRunnable != null) searchHandler.removeCallbacks(searchRunnable);
                searchRunnable = () -> executeSearch(q, navController);
                searchHandler.postDelayed(searchRunnable, 150);
            }
        });

        binding.searchView.addTransitionListener((searchView, previousState, newState) -> {
            updateBackCallback();
            if (newState == SearchView.TransitionState.SHOWN) {
                executeSearch(binding.searchView.getText().toString(), navController);
            }
        });
    }

    private void executeSearch(String rawQuery, @NonNull NavController navController) {
        String q = rawQuery == null ? "" : rawQuery.trim().toLowerCase(Locale.getDefault());
        new Thread(() -> {
            List<SearchHit> hits = new ArrayList<>();

            if (q.isEmpty() || "pregnancy calculator edd lmp gestational".contains(q)) {
                hits.add(new SearchHit("Pregnancy Calculator", "Tools • EDD & Gestational Age",
                        () -> navController.navigate(R.id.nav_pregnancy)));
            }
            if (q.isEmpty() || "rabies im id pep vaccine calculator".contains(q)) {
                hits.add(new SearchHit("Rabies IM/ID Calculator", "Tools • PEP Dose Schedule",
                        () -> navController.navigate(R.id.nav_rabies)));
            }

            if (!q.isEmpty()) {
                List<NoteEntity> notes = NotesDatabaseHelper.getInstance(this).getAllNotes();
                for (NoteEntity note : notes) {
                    String title = note.title != null ? note.title : "";
                    String body = note.content != null ? note.content : "";
                    if (title.toLowerCase(Locale.getDefault()).contains(q)
                            || body.toLowerCase(Locale.getDefault()).contains(q)) {
                        long noteId = note.id;
                        hits.add(new SearchHit(
                                title.isEmpty() ? "Untitled Note" : title,
                                "Clinical Note",
                                () -> NoteEditorActivity.startView(this, noteId)));
                    }
                }

                List<OpdPatientSummary> patients =
                        OpdDatabaseHelper.getInstance(this).searchPatientSummaries(q);
                for (OpdPatientSummary summary : patients) {
                    OpdPatientEntity p = summary.patient;
                    long patientId = p.id;
                    List<String> subParts = new ArrayList<>();
                    subParts.add("OPD");
                    if (!p.age.trim().isEmpty()) subParts.add(p.age + " yrs");
                    if (!p.gender.trim().isEmpty()) subParts.add(p.gender);
                    if (!p.phone.trim().isEmpty()) subParts.add(p.phone);
                    if (!p.address.trim().isEmpty()) subParts.add(p.address);
                    if (subParts.size() == 1 && !p.regNo.trim().isEmpty()) {
                        subParts.add("Reg " + p.regNo);
                    }
                    hits.add(new SearchHit(
                            p.name,
                            String.join(" • ", subParts),
                            () -> {
                                binding.searchView.hide();
                                OpdPatientDetailActivity.start(this, patientId);
                            }));
                }
            }

            runOnUiThread(() -> {
                searchAdapter.submitList(hits);
                binding.textNoResults.setVisibility(hits.isEmpty() ? View.VISIBLE : View.GONE);
            });
        }, "doctor-search").start();
    }
}
