package com.miqu.android.search.assistant;
public class Message {
    private String message;
    private boolean isSent; // true if sent, false if received

    public Message(String message, boolean isSent) {
        this.message = message;
        this.isSent = isSent;
    }

    public String getMessage() {
        return message;
    }

    public boolean isSent() {
        return isSent;
    }
    public void setMessage(String message) {
        this.message = message;
    }

}
