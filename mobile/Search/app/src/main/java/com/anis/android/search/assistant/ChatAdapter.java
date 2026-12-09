package com.anis.android.search.assistant;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.anis.android.search.R;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.List;

public class ChatAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
    private SharedPreferences chatPreferences;

    private static final int VIEW_TYPE_SENT = 1;
    private static final int VIEW_TYPE_RECEIVED = 2;

    private List<Message> messageList;
    private Context context;

    public ChatAdapter(List<Message> messageList, Context context) {
        this.messageList = messageList;
        this.context = context;
    }

    @Override
    public int getItemViewType(int position) {
        if (messageList.get(position).isSent()) {
            return VIEW_TYPE_SENT;
        } else {
            return VIEW_TYPE_RECEIVED;
        }
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        if (viewType == VIEW_TYPE_SENT) {
            View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_message_sent, parent, false);
            return new SentMessageHolder(view);
        } else {
            View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_message_received, parent, false);
            return new ReceivedMessageHolder(view);
        }
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        Message message = messageList.get(position);

        if (holder.getItemViewType() == VIEW_TYPE_SENT) {
            ((SentMessageHolder) holder).bind(message);
        } else {
            ((ReceivedMessageHolder) holder).bind(message);
        }
    }
@Override
public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position, @NonNull List<Object> payloads) {
    if (!payloads.isEmpty()) {
        // ✅ Partial update: just update text
        Message message = messageList.get(position);
        if (holder instanceof SentMessageHolder) {
            ((SentMessageHolder) holder).messageText.setText(message.getMessage());
        } else if (holder instanceof ReceivedMessageHolder) {
            ((ReceivedMessageHolder) holder).messageText.setText(message.getMessage());
        }
    } else {
        // 🔵 Full update
        super.onBindViewHolder(holder, position, payloads);
    }
}


    @Override
    public int getItemCount() {
        return messageList.size();
    }

    static class SentMessageHolder extends RecyclerView.ViewHolder {
        TextView messageText;

        SentMessageHolder(View itemView) {
            super(itemView);
            messageText = itemView.findViewById(R.id.text_message);
        }

        void bind(Message message) {
            messageText.setText(message.getMessage());
        }
    }

    static class ReceivedMessageHolder extends RecyclerView.ViewHolder {
        TextView messageText;

        ReceivedMessageHolder(View itemView) {
            super(itemView);
            messageText = itemView.findViewById(R.id.text_message);
        }

        void bind(Message message) {
            messageText.setText(message.getMessage());
        }
    }

    private void saveChat() {
        chatPreferences = context.getSharedPreferences("chatPreferences",Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = chatPreferences.edit();


        JSONArray jsonArray = new JSONArray();

        for (Message message : messageList) {
            JSONObject messageObject = new JSONObject();
            try {
                if (message.isSent()) {
                    messageObject.put("role", "user");
                } else {
                    messageObject.put("role", "assistant");
                }
                messageObject.put("content", message.getMessage());
                jsonArray.put(messageObject);
            } catch (JSONException e) {
                e.printStackTrace();
            }
        }
        editor.putString("CHAT_HISTORY",jsonArray.toString());
        editor.apply();
    }

}
