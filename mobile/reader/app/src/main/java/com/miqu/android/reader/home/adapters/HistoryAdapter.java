package com.miqu.android.reader.home.adapters;

import android.text.format.DateFormat;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.appcompat.widget.AppCompatImageView;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.reader.R;
import com.miqu.android.reader.home.dataclass.HistoryItem;
import com.google.android.material.textview.MaterialTextView;

import java.util.List;

public class HistoryAdapter extends RecyclerView.Adapter<HistoryAdapter.HistoryViewHolder> {
    private final List<HistoryItem> historyList;
    public interface OnHistoryItemInteractionListener {
        void onItemClick(HistoryItem item);
        void onOptionsClick(HistoryItem item, int position);
    }

    private final OnHistoryItemInteractionListener listener;

    public HistoryAdapter(List<HistoryItem> historyList, OnHistoryItemInteractionListener listener) {
        this.historyList = historyList;
        this.listener = listener;
    }

    @NonNull
    @Override
    public HistoryViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_pdf, parent, false);
        return new HistoryViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull HistoryViewHolder holder, int position) {
        holder.bind(historyList.get(position), position);
    }

    @Override
    public int getItemCount() {
        return historyList.size();
    }

   public class HistoryViewHolder extends RecyclerView.ViewHolder {
        MaterialTextView pdfName, pdfInfo;
        AppCompatImageView icon, options;

        HistoryViewHolder(@NonNull View itemView) {
            super(itemView);
            pdfName = itemView.findViewById(R.id.textPdfName);
            pdfInfo = itemView.findViewById(R.id.textPdfInfo);
            icon = itemView.findViewById(R.id.imagePdfIcon);
            options = itemView.findViewById(R.id.options_button);
        }

       void bind(HistoryItem history, int position) {
           pdfName.setText(history.getFileName());
           String formattedDate = DateFormat.format("MMM dd, yyyy hh:mm a", history.getLastOpenedTime()).toString();
           pdfInfo.setText("Last read: " + formattedDate);
           icon.setImageResource(R.drawable.ic_pdf);

           itemView.setOnClickListener(v -> {
               listener.onItemClick(history);
           });


           options.setOnClickListener(new View.OnClickListener() {
               @Override
               public void onClick(View v) {
                   listener.onOptionsClick(history, position);
               }
           });

       }




    }


}
