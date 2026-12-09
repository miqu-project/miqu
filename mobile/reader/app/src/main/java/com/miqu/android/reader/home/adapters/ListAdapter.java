package com.miqu.android.reader.home.adapters;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.text.format.DateFormat;
import android.text.format.Formatter;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.appcompat.widget.AppCompatImageView;
import androidx.appcompat.widget.PopupMenu;
import androidx.core.content.FileProvider;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.reader.R;
import com.miqu.android.reader.pdfreader.utils.FileUtils;
import com.miqu.android.reader.pdfreader.activity.PdfReaderActivity;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.textview.MaterialTextView;

import java.io.File;
import java.util.Date;
import java.util.List;

public class ListAdapter extends RecyclerView.Adapter<ListAdapter.PdfViewHolder> {

    private List<File> pdfList;
    private final Context context;

    public ListAdapter(Context context, List<File> pdfList) {
        this.context = context;
        this.pdfList = pdfList;
    }

    @NonNull
    @Override
    public PdfViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(context).inflate(R.layout.item_pdf, parent, false);
        return new PdfViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull PdfViewHolder holder, int position) {
        File pdfFile = pdfList.get(position);

        holder.pdfName.setText(pdfFile.getName());

        // Format file size
        String sizeString = Formatter.formatShortFileSize(context, pdfFile.length());

        // Format modified date
        String dateString = DateFormat.format("MMM dd, yyyy", new Date(pdfFile.lastModified())).toString();

        // Combine info
        String infoText = sizeString + " • " + dateString;
        holder.pdfInfo.setText(infoText);

        // Open PDF in ReaderActivity
        holder.itemView.setOnClickListener(v -> {
            Uri uri = FileProvider.getUriForFile(context, "com.miqu.android.reader.fileprovider", pdfFile);
            Intent intent = new Intent(context, PdfReaderActivity.class);
            intent.putExtra("file_uri", uri);
            intent.putExtra("file_name",pdfFile.getName());
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            context.startActivity(intent);
        });
        holder.optionsButton.setOnClickListener(v -> {
            PopupMenu popup = new PopupMenu(context, holder.optionsButton);
            popup.getMenuInflater().inflate(R.menu.pdf_item_menu, popup.getMenu());
            popup.setOnMenuItemClickListener(item -> {
                int id = item.getItemId();

                if (id == R.id.menu_share) {
                    sharePdf(pdfFile);
                    return true;
                } else if (id == R.id.menu_delete) {
                    confirmDelete(pdfFile, position);
                    return true;
                } else if (id == R.id.menu_info) {
                    showPdfInfo(pdfFile);
                    return true;
                } else {
                    return false;
                }
            });


            popup.show();
        });


    }
    private void sharePdf(File pdfFile) {
        Uri uri = FileProvider.getUriForFile(context, "com.miqu.android.reader.fileprovider", pdfFile);
        Intent shareIntent = new Intent(Intent.ACTION_SEND);
        shareIntent.setType("application/pdf");
        shareIntent.putExtra(Intent.EXTRA_STREAM, uri);
        shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        context.startActivity(Intent.createChooser(shareIntent, "Share PDF"));
    }

    private void confirmDelete(File pdfFile, int position) {
        new MaterialAlertDialogBuilder(context)
                .setTitle("Delete File?")
                .setMessage("This will permanently delete the file from internal storage. Are you sure?")
                .setPositiveButton("Delete", (dialog, which) -> {
                    File tempFile = new File(pdfFile.getAbsolutePath());
                    pdfList.remove(position);
                    notifyItemRemoved(position);

                    if (pdfFile.delete()) {
                        Snackbar.make(((Activity) context).findViewById(android.R.id.content),
                                        "File deleted", Snackbar.LENGTH_LONG)
                                .setAction("Undo", v -> {
                                    pdfList.add(position, tempFile);
                                    notifyItemInserted(position);
                                    Snackbar.make(((Activity) context).findViewById(android.R.id.content),
                                            "Undo only restored UI. File was already deleted from storage.",
                                            Snackbar.LENGTH_SHORT).show();
                                })
                                .show();
                    } else {
                        pdfList.add(position, tempFile);
                        notifyItemInserted(position);
                        new android.app.AlertDialog.Builder(context)
                                .setMessage("Failed to delete file.")
                                .setPositiveButton("OK", null)
                                .show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showPdfInfo(File pdfFile) {
        new MaterialAlertDialogBuilder(context)
                .setTitle(pdfFile.getName())
                .setMessage(FileUtils.getFileSizeString(pdfFile.length())
                        + "\n" + DateFormat.format("MMM dd, yyyy", new Date(pdfFile.lastModified()))
                        + "\n\n" + pdfFile.getPath())
                .setPositiveButton("OK", null)
                .show();
    }

    private void showOptionsDialog(File pdfFile, int position) {
        String[] options = {"Share", "Delete", "Info"};
        new MaterialAlertDialogBuilder(context)
                .setTitle(pdfFile.getName())
                .setItems(options, (dialog, which) -> {
                    switch (which) {
                        case 0: // Share
                            Uri uri = FileProvider.getUriForFile(context, "com.miqu.android.reader.fileprovider", pdfFile);
                            Intent shareIntent = new Intent(Intent.ACTION_SEND);
                            shareIntent.setType("application/pdf");
                            shareIntent.putExtra(Intent.EXTRA_STREAM, uri);
                            shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            context.startActivity(Intent.createChooser(shareIntent, "Share PDF"));
                            break;

                        case 1: // Delete
                            new MaterialAlertDialogBuilder(context)
                                    .setTitle("Delete File?")
                                    .setMessage("This will permanently delete the file from internal storage. Are you sure?")
                                    .setPositiveButton("Delete", (confirmDialog, whichButton) -> {
                                        File deletedFile = pdfFile;
                                        int deletedPosition = position;

                                        // Save reference to restore if needed
                                        File tempFile = new File(pdfFile.getAbsolutePath());
                                        pdfList.remove(deletedPosition);
                                        notifyItemRemoved(deletedPosition);

                                        if (deletedFile.delete()) {
                                            // Show Snackbar with Undo option
                                            Snackbar.make(((Activity) context).findViewById(android.R.id.content),
                                                            "File deleted", Snackbar.LENGTH_LONG)
                                                    .setAction("Undo", v -> {
                                                        // File is already deleted; you can only restore UI
                                                        pdfList.add(deletedPosition, tempFile);
                                                        notifyItemInserted(deletedPosition);
                                                        Snackbar.make(((Activity) context).findViewById(android.R.id.content),
                                                                "Undo only restored UI. File was already deleted from storage.",
                                                                Snackbar.LENGTH_SHORT).show();
                                                    })
                                                    .show();
                                        } else {
                                            // If delete failed, restore item to list
                                            pdfList.add(deletedPosition, tempFile);
                                            notifyItemInserted(deletedPosition);

                                            new android.app.AlertDialog.Builder(context)
                                                    .setMessage("Failed to delete file.")
                                                    .setPositiveButton("OK", null)
                                                    .show();
                                        }
                                    })
                                    .setNegativeButton("Cancel", null)
                                    .show();
                            break;
                        case 2: // Delete
                            new MaterialAlertDialogBuilder(context)
                                    .setTitle(pdfFile.getName())
                                    .setMessage(FileUtils.getFileSizeString(pdfFile.length())+ "\n"  + DateFormat.format("MMM dd, yyyy", new Date(pdfFile.lastModified())) +  "\n\n" + pdfFile.getPath())
                                    .setPositiveButton("Ok", null)
                                    .show();
                            break;
                    }
                })
                .show();
    }

    @Override
    public int getItemCount() {
        return pdfList.size();
    }

    public void updateList(List<File> newList) {
        this.pdfList = newList;
        notifyDataSetChanged();
    }

    static class PdfViewHolder extends RecyclerView.ViewHolder {
      MaterialTextView pdfName;
        MaterialTextView pdfInfo;
        AppCompatImageView optionsButton;

        public PdfViewHolder(@NonNull View itemView) {
            super(itemView);
            pdfName = itemView.findViewById(R.id.textPdfName);
            pdfInfo = itemView.findViewById(R.id.textPdfInfo);
            optionsButton = itemView.findViewById(R.id.options_button);
        }
    }
}
