package com.nexaplay.video;

import java.util.Locale;

public class VideoItem {
    public String id, title, path, folderName, vaultFileName;
    public String mimeType, videoCodec, audioCodec, containerFormat, safTreeUri;
    public long duration, size, dateAdded, dateModified;
    public int width, height, bitrate, audioChannels, audioSampleRate;
    public float frameRate;
    public boolean hasSrt, isVaultItem, isNetworkItem, orientationVerified, isAudioOnly;

    public boolean is4K() {
        return !isAudioOnly && (width >= 3800 || height >= 2100);
    }

    public boolean is1080pOrHigher() {
        return !isAudioOnly && Math.max(width, height) >= 1900;
    }

    public boolean isNew() {
        return dateAdded >= (System.currentTimeMillis() / 1000L) - 604800L;
    }

    public String getExtension() {
        if (title == null) return "";
        int dot = title.lastIndexOf('.');
        if (dot > 0 && dot < title.length() - 1) {
            return title.substring(dot + 1).toLowerCase(Locale.US);
        }
        return "";
    }

    public String getQualityBadge() {
        if (isAudioOnly) return "AUDIO";
        int minSide = Math.min(width, height);
        int maxSide = Math.max(width, height);
        if (maxSide >= 3800 || minSide >= 2100) return "4K";
        if (maxSide >= 2500 || minSide >= 1400) return "2K";
        if (maxSide >= 1900 || minSide >= 1060) return "1080p";
        if (maxSide >= 1260 || minSide >= 700) return "720p";
        if (minSide >= 460) return "480p";
        return "";
    }
}
