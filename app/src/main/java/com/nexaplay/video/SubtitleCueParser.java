package com.nexaplay.video;

import androidx.annotation.Nullable;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class SubtitleCueParser {

    public static final class Cue {
        public final long startMs;
        public final long endMs;
        public final String text;
        @Nullable public final String styledHtml;

        public Cue(long startMs, long endMs, String text) {
            this(startMs, endMs, text, null);
        }

        public Cue(long startMs, long endMs, String text, @Nullable String styledHtml) {
            this.startMs = startMs;
            this.endMs = endMs;
            this.text = text;
            this.styledHtml = styledHtml;
        }
    }

    private static final Pattern TIMECODE_LINE = Pattern.compile(
            "^\\s*(?:(\\d{1,2}):)?(\\d{1,2}):(\\d{2})[.,](\\d{2,3})\\s*-->\\s*(?:(\\d{1,2}):)?(\\d{1,2}):(\\d{2})[.,](\\d{2,3}).*$");

    private SubtitleCueParser() {}

    private static final long MAX_SUBTITLE_FILE_BYTES = 10L * 1024L * 1024L;

    public static List<Cue> parse(File file, @Nullable String charsetName) {
        if (file == null || !file.isFile() || !file.canRead()) {
            return Collections.emptyList();
        }
        long fileLen = file.length();
        if (fileLen <= 0L || fileLen > MAX_SUBTITLE_FILE_BYTES) {
            return Collections.emptyList();
        }
        Charset cs = StandardCharsets.UTF_8;
        if (charsetName != null && !charsetName.trim().isEmpty()) {
            try {
                cs = Charset.forName(charsetName.trim());
            } catch (Exception ignored) {
                cs = StandardCharsets.UTF_8;
            }
        }
        StringBuilder sb = new StringBuilder((int) Math.min(2_000_000L, Math.max(256L, fileLen)));
        try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(file), cs))) {
            char[] buf = new char[8192];
            int n;
            long totalChars = 0L;
            while ((n = br.read(buf)) != -1) {
                totalChars += n;
                if (totalChars > MAX_SUBTITLE_FILE_BYTES) {
                    return Collections.emptyList();
                }
                sb.append(buf, 0, n);
            }
        } catch (Exception e) {
            return Collections.emptyList();
        }
        String name = file.getName().toLowerCase(Locale.US);
        return parseString(sb.toString(), name.endsWith(".ass") || name.endsWith(".ssa"));
    }

    public static List<Cue> parseString(@Nullable String rawContent) {
        if (rawContent == null || rawContent.isEmpty()) return Collections.emptyList();
        String head = rawContent.length() > 400 ? rawContent.substring(0, 400) : rawContent;
        boolean looksAss = head.contains("[Script Info]") || head.contains("[Events]") || rawContent.contains("\nDialogue:");
        return parseString(rawContent, looksAss);
    }

    public static List<Cue> parseString(@Nullable String rawContent, boolean forceAss) {
        if (rawContent == null || rawContent.isEmpty()) return Collections.emptyList();
        String content = rawContent;
        if (content.charAt(0) == '\uFEFF') {
            content = content.substring(1);
        }
        content = content.replace("\r\n", "\n").replace('\r', '\n');
        List<Cue> cues = forceAss ? parseAss(content) : parseSrtOrVtt(content);
        if (cues.isEmpty() && !forceAss && content.contains("Dialogue:")) {
            cues = parseAss(content);
        }
        if (cues.size() > 1) {
            Collections.sort(cues, Comparator.comparingLong(c -> c.startMs));
        }
        return cues;
    }

    private static List<Cue> parseSrtOrVtt(String content) {
        ArrayList<Cue> out = new ArrayList<>();
        String[] lines = content.split("\n", -1);
        int i = 0;
        int n = lines.length;
        while (i < n) {
            String line = lines[i].trim();
            if (line.isEmpty() || line.equalsIgnoreCase("WEBVTT")
                    || line.startsWith("NOTE") || line.startsWith("STYLE") || line.startsWith("REGION")) {
                i++;
                continue;
            }
            Matcher m = TIMECODE_LINE.matcher(line);
            if (!m.matches()) {
                // Possibly a numeric cue index line in SRT; peek next line
                if (i + 1 < n) {
                    Matcher mNext = TIMECODE_LINE.matcher(lines[i + 1].trim());
                    if (mNext.matches()) {
                        m = mNext;
                        i++;
                    } else {
                        i++;
                        continue;
                    }
                } else {
                    i++;
                    continue;
                }
            }

            long startMs = parseTimeGroup(m, 1);
            long endMs = parseTimeGroup(m, 5);
            i++;
            StringBuilder textSb = new StringBuilder();
            StringBuilder htmlSb = new StringBuilder();
            boolean hitNextTimecode = false;
            while (i < n) {
                String tLine = lines[i];
                if (tLine.trim().isEmpty()) break;
                if (TIMECODE_LINE.matcher(tLine.trim()).matches()) {
                    hitNextTimecode = true;
                    break;
                }
                if (textSb.length() > 0) {
                    textSb.append('\n');
                    htmlSb.append("<br/>");
                }
                textSb.append(cleanCueText(tLine));
                htmlSb.append(sanitizeCueHtml(tLine));
                i++;
            }
            String cleaned = textSb.toString().trim();
            String styled = htmlSb.toString().trim();
            if (!cleaned.isEmpty() && endMs > startMs) {
                out.add(new Cue(startMs, endMs, cleaned, styled.isEmpty() ? null : styled));
            }
            if (!hitNextTimecode) {
                i++;
            }
        }
        return out;
    }

    private static List<Cue> parseAss(String content) {
        ArrayList<Cue> out = new ArrayList<>();
        String[] lines = content.split("\n");
        int startIdx = 1;
        int endIdx = 2;
        int textIdx = 9;
        int fieldCount = 10;

        boolean inEventsSection = !content.contains("[Events]");
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.startsWith("[") && line.endsWith("]")) {
                inEventsSection = line.equalsIgnoreCase("[Events]");
                continue;
            }
            if (inEventsSection && line.startsWith("Format:")) {
                String spec = line.substring(7).trim();
                String[] cols = spec.split(",");
                fieldCount = cols.length;
                for (int c = 0; c < cols.length; c++) {
                    String col = cols[c].trim().toLowerCase(Locale.US);
                    if ("start".equals(col)) startIdx = c;
                    else if ("end".equals(col)) endIdx = c;
                    else if ("text".equals(col)) textIdx = c;
                }
            } else if (line.startsWith("Dialogue:")) {
                String body = line.substring(9).trim();
                String[] parts = body.split(",", Math.max(fieldCount, textIdx + 1));
                if (parts.length <= Math.max(Math.max(startIdx, endIdx), textIdx)) continue;
                long s = parseAssTimestamp(parts[startIdx].trim());
                long e = parseAssTimestamp(parts[endIdx].trim());
                String txt = parts[textIdx]
                        .replace("\\N", "\n")
                        .replace("\\n", "\n")
                        .replace("\\h", " ");
                txt = cleanCueText(txt).trim();
                if (s >= 0 && e > s && !txt.isEmpty()) {
                    out.add(new Cue(s, e, txt));
                }
            }
        }
        return out;
    }

    private static long parseTimeGroup(Matcher m, int offset) {
        String hStr = m.group(offset);
        long h = hStr != null ? Long.parseLong(hStr) : 0L;
        long min = Long.parseLong(m.group(offset + 1));
        long sec = Long.parseLong(m.group(offset + 2));
        String msStr = m.group(offset + 3);
        long ms = Long.parseLong(msStr);
        if (msStr.length() == 2) ms *= 10L;
        return ((h * 3600L) + (min * 60L) + sec) * 1000L + ms;
    }

    private static long parseAssTimestamp(String t) {
        // Format: H:MM:SS.cc
        try {
            String[] parts = t.split(":");
            if (parts.length != 3) return -1L;
            long h = Long.parseLong(parts[0].trim());
            long m = Long.parseLong(parts[1].trim());
            String secPart = parts[2].trim();
            int dot = secPart.indexOf('.');
            long sec;
            long ms = 0L;
            if (dot >= 0) {
                sec = Long.parseLong(secPart.substring(0, dot));
                String frac = secPart.substring(dot + 1);
                if (frac.length() == 2) ms = Long.parseLong(frac) * 10L;
                else if (frac.length() >= 3) ms = Long.parseLong(frac.substring(0, 3));
                else if (frac.length() == 1) ms = Long.parseLong(frac) * 100L;
            } else {
                sec = Long.parseLong(secPart);
            }
            return ((h * 3600L) + (m * 60L) + sec) * 1000L + ms;
        } catch (Exception e) {
            return -1L;
        }
    }

    private static String cleanCueText(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        // Strip ASS override blocks {...} and VTT/SRT inline tags <...>
        String s = raw.replaceAll("\\{[^}]*\\}", "").replaceAll("<[^>]+>", "");
        return s.replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">");
    }

    private static final Pattern SAFE_INLINE_TAG = Pattern.compile(
            "(?is)<(/?)(b|i|u|font(?:\\s+color\\s*=\\s*['\"]?(#[0-9a-f]{3,8}|[a-z]+)['\"]?)?)\\s*>");

    private static String sanitizeCueHtml(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String noAss = raw.replaceAll("\\{[^}]*\\}", "");
        StringBuilder sb = new StringBuilder(noAss.length());
        Matcher m = SAFE_INLINE_TAG.matcher(noAss);
        int last = 0;
        boolean hasSafeTag = false;
        while (m.find()) {
            sb.append(escapeNonTagChunk(noAss.substring(last, m.start())));
            String slash = m.group(1) != null ? m.group(1) : "";
            String body = m.group(2) != null ? m.group(2).toLowerCase(Locale.US) : "";
            String color = m.group(3);
            if (!slash.isEmpty()) {
                String tagName = body.startsWith("font") ? "font" : body;
                sb.append("</").append(tagName).append('>');
                hasSafeTag = true;
            } else if (body.startsWith("font")) {
                if (color != null && !color.isEmpty()) {
                    sb.append("<font color=\"").append(color).append("\">");
                    hasSafeTag = true;
                }
            } else {
                sb.append('<').append(body).append('>');
                hasSafeTag = true;
            }
            last = m.end();
        }
        sb.append(escapeNonTagChunk(noAss.substring(last)));
        return hasSafeTag ? sb.toString() : "";
    }

    private static String escapeNonTagChunk(String s) {
        String stripped = s.replaceAll("<[^>]+>", "");
        return stripped.replace("&nbsp;", " ");
    }

    private static String escapeHtmlPlain(String s) {
        if (s == null || s.isEmpty()) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\n", "<br/>");
    }

    @Nullable
    public static String findActiveText(@Nullable List<Cue> cues, long timeMs) {
        if (cues == null || cues.isEmpty() || timeMs < 0L) return null;
        int lo = 0;
        int hi = cues.size() - 1;
        int firstCandidate = cues.size();
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (cues.get(mid).startMs <= timeMs) {
                lo = mid + 1;
            } else {
                firstCandidate = mid;
                hi = mid - 1;
            }
        }
        int idx = firstCandidate - 1;
        if (idx < 0) return null;

        StringBuilder sb = null;
        // Scan backward across potential overlapping cues (capped at 12 for speed)
        int floor = Math.max(0, idx - 12);
        for (int i = floor; i <= idx; i++) {
            Cue c = cues.get(i);
            if (timeMs >= c.startMs && timeMs <= c.endMs) {
                if (sb == null) {
                    sb = new StringBuilder(c.text);
                } else {
                    sb.append('\n').append(c.text);
                }
            }
        }
        return sb != null ? sb.toString() : null;
    }

    @Nullable
    public static String findActiveStyledHtml(@Nullable List<Cue> cues, long timeMs) {
        if (cues == null || cues.isEmpty() || timeMs < 0L) return null;
        int lo = 0;
        int hi = cues.size() - 1;
        int firstCandidate = cues.size();
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (cues.get(mid).startMs <= timeMs) {
                lo = mid + 1;
            } else {
                firstCandidate = mid;
                hi = mid - 1;
            }
        }
        int idx = firstCandidate - 1;
        if (idx < 0) return null;

        StringBuilder sb = null;
        boolean anyStyled = false;
        int floor = Math.max(0, idx - 12);
        for (int i = floor; i <= idx; i++) {
            Cue c = cues.get(i);
            if (timeMs >= c.startMs && timeMs <= c.endMs) {
                if (c.styledHtml != null && !c.styledHtml.isEmpty()) anyStyled = true;
                String part = (c.styledHtml != null && !c.styledHtml.isEmpty())
                        ? c.styledHtml
                        : escapeHtmlPlain(c.text);
                if (sb == null) sb = new StringBuilder(part);
                else sb.append("<br/>").append(part);
            }
        }
        return (anyStyled && sb != null) ? sb.toString() : null;
    }
}
