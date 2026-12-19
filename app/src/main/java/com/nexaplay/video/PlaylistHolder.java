package com.nexaplay.video;

import java.util.ArrayList;

public class PlaylistHolder {
    public static ArrayList<VideoItem> currentList = new ArrayList<>();
    public static int currentIndex = 0;
    public static boolean startInBg = false;
    public static String lastPlayedPath = null;

    public static boolean moveItem(int from, int to) {
        if (currentList == null || from < 0 || to < 0 || from >= currentList.size() || to >= currentList.size() || from == to) {
            return false;
        }
        VideoItem item = currentList.remove(from);
        currentList.add(to, item);
        if (currentIndex == from) {
            currentIndex = to;
        } else if (from < currentIndex && to >= currentIndex) {
            currentIndex--;
        } else if (from > currentIndex && to <= currentIndex) {
            currentIndex++;
        }
        return true;
    }

    public static boolean removeItem(int index) {
        if (currentList == null || index < 0 || index >= currentList.size()) return false;
        currentList.remove(index);
        if (currentList.isEmpty()) {
            currentIndex = 0;
            return true;
        }
        if (index < currentIndex) {
            currentIndex--;
        } else if (currentIndex >= currentList.size()) {
            currentIndex = currentList.size() - 1;
        }
        return true;
    }
}
