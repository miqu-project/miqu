package com.miqu.android.doctor.ui.search;

import android.content.res.TypedArray;
import android.graphics.Color;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.color.MaterialColors;

import java.util.ArrayList;
import java.util.List;

/**
 * Adapter for Doctor's unified SearchView across Tools, Clinical Notes, and OPD Patients.
 */
public final class UnifiedSearchAdapter
        extends RecyclerView.Adapter<UnifiedSearchAdapter.Holder> {

    public static final class SearchHit {
        public final String title;
        public final String subtitle;
        public final Runnable onClick;

        public SearchHit(@NonNull String title, @NonNull String subtitle, @NonNull Runnable onClick) {
            this.title = title;
            this.subtitle = subtitle;
            this.onClick = onClick;
        }
    }

    public interface OnHitClick {
        void onClick(SearchHit hit);
    }

    private final List<SearchHit> items = new ArrayList<>();
    private final OnHitClick listener;

    public UnifiedSearchAdapter(@NonNull OnHitClick listener) {
        this.listener = listener;
    }

    public void submitList(@NonNull List<SearchHit> list) {
        items.clear();
        items.addAll(list);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        float d = parent.getResources().getDisplayMetrics().density;
        int padH = Math.round(20 * d);
        int padV = Math.round(12 * d);
        int gap = Math.round(3 * d);

        LinearLayout container = new LinearLayout(parent.getContext());
        container.setOrientation(LinearLayout.VERTICAL);
        container.setLayoutParams(new RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        container.setPadding(padH, padV, padH, padV);

        TypedArray ta = parent.getContext().obtainStyledAttributes(
                new int[]{android.R.attr.selectableItemBackground});
        container.setBackground(ta.getDrawable(0));
        ta.recycle();

        TextView title = new TextView(parent.getContext());
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        title.setTextColor(MaterialColors.getColor(title, android.R.attr.textColorPrimary, Color.BLACK));
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);

        TextView subtitle = new TextView(parent.getContext());
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        subtitle.setTextColor(MaterialColors.getColor(
                subtitle, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY));
        subtitle.setMaxLines(1);
        subtitle.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = gap;
        subtitle.setLayoutParams(subLp);

        container.addView(title);
        container.addView(subtitle);
        return new Holder(container, title, subtitle);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        SearchHit hit = items.get(position);
        holder.title.setText(hit.title);
        holder.subtitle.setText(hit.subtitle);
        holder.itemView.setOnClickListener(v -> listener.onClick(hit));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final TextView title;
        final TextView subtitle;

        Holder(@NonNull View itemView, @NonNull TextView title, @NonNull TextView subtitle) {
            super(itemView);
            this.title = title;
            this.subtitle = subtitle;
        }
    }
}
