package com.nexaplay.video;

public class BookmarkItem {
    public long positionMs;
    public String label;
    public long createdAt;

    public BookmarkItem(long positionMs, String label, long createdAt) {
        this.positionMs = positionMs;
        this.label = label;
        this.createdAt = createdAt;
    }
}
