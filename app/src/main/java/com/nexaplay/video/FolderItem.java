package com.nexaplay.video;

import java.util.ArrayList;

public class FolderItem {
    public String name;
    public String pathOrUri;
    public boolean isSafFolder;
    public ArrayList<VideoItem> videos = new ArrayList<>();

    public FolderItem(String name) {
        this.name = name;
    }

    public String uniqueKey() {
        if (isSafFolder) {
            return (pathOrUri != null ? pathOrUri : "") + "::" + (name != null ? name : "");
        }
        if (pathOrUri != null && !pathOrUri.isEmpty()) return pathOrUri;
        return name != null ? name : "";
    }
}
