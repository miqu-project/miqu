package com.miqu.android.recitation.ui.learn;

import android.content.Context;
import android.content.Intent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.card.MaterialCardView;
import com.miqu.android.recitation.R;
import com.miqu.android.recitation.ui.more.MushafActivity;

import java.util.Arrays;
import java.util.List;

public final class MushafsBottomSheet {

    public static final class MushafOption {
        public final String id;
        public final String title;
        public final String subtitle;

        public MushafOption(String id, String title, String subtitle) {
            this.id = id;
            this.title = title;
            this.subtitle = subtitle;
        }
    }

    private MushafsBottomSheet() {}

    public static void show(@NonNull Context context) {
        List<MushafOption> options = Arrays.asList(
                new MushafOption(
                        MushafActivity.MUSHAF_INDOPAK_15_HIFZ,
                        context.getString(R.string.mushaf_indopak_15_hifz_title),
                        context.getString(R.string.mushaf_indopak_15_hifz_desc)
                ),
                new MushafOption(
                        MushafActivity.MUSHAF_MADANI_KING_FAHAD,
                        context.getString(R.string.mushaf_king_fahad_15_title),
                        context.getString(R.string.mushaf_king_fahad_15_desc)
                )
        );

        BottomSheetDialog dialog = new BottomSheetDialog(context);
        View sheetView = LayoutInflater.from(context).inflate(R.layout.bottom_sheet_mushafs, null);

        RecyclerView recycler = sheetView.findViewById(R.id.recyclerMushafs);
        recycler.setLayoutManager(new LinearLayoutManager(context));
        recycler.setAdapter(new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            @NonNull
            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                View item = LayoutInflater.from(parent.getContext())
                        .inflate(R.layout.item_mushaf, parent, false);
                return new RecyclerView.ViewHolder(item) {};
            }

            @Override
            public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
                MushafOption option = options.get(position);
                MaterialCardView card = holder.itemView.findViewById(R.id.cardMushafItem);
                TextView title = holder.itemView.findViewById(R.id.textMushafTitle);
                TextView subtitle = holder.itemView.findViewById(R.id.textMushafSubtitle);

                title.setText(option.title);
                subtitle.setText(option.subtitle);
                card.setOnClickListener(v -> {
                    dialog.dismiss();
                    Intent intent = new Intent(context, MushafActivity.class);
                    intent.putExtra(MushafActivity.EXTRA_MUSHAF_ID, option.id);
                    context.startActivity(intent);
                });
            }

            @Override
            public int getItemCount() {
                return options.size();
            }
        });

        dialog.setContentView(sheetView);
        dialog.getBehavior().setSkipCollapsed(true);
        dialog.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
        dialog.show();
    }
}
