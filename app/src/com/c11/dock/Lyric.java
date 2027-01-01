package com.c11.dock;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 解析好的整首歌歌词：按时间排序的行 + 二分查当前行。
 *
 * 输入是标准 LRC 文本（[mm:ss.xx]歌词），只用到时间和文本，不依赖任何第三方歌词协议。
 */
final class Lyric {

    /** [mm:ss] / [mm:ss.xx] / [mm:ss.xxx]，毫秒只取前三位。 */
    private static final Pattern TAG = Pattern.compile("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]");
    private static final Pattern OFFSET = Pattern.compile("\\[offset:\\s*([+-]?\\d+)\\s*]", Pattern.CASE_INSENSITIVE);

    final long[] times;
    final String[] lines;
    /** [offset:xx] 元数据：正数整体往后挪。 */
    private final long offsetMs;

    private Lyric(long[] times, String[] lines, long offsetMs) {
        this.times = times;
        this.lines = lines;
        this.offsetMs = offsetMs;
    }

    boolean isEmpty() {
        return times.length == 0;
    }

    /** 当前播放位置对应的行号；-1 表示还没到第一句。 */
    int indexAt(long posMs) {
        long p = posMs + offsetMs;
        int lo = 0;
        int hi = times.length - 1;
        int ans = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (times[mid] <= p) {
                ans = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return ans;
    }

    /** 第 i 句在播放时间轴上的起始毫秒（已扣掉 [offset]）。 */
    long startOf(int i) {
        if (i < 0 || i >= times.length) {
            return 0L;
        }
        return times[i] - offsetMs;
    }

    /** 第 i 句的结束毫秒：下一句开始时间；最后一句按 6 秒算。 */
    long endOf(int i) {
        if (i < 0 || i >= times.length) {
            return 0L;
        }
        if (i + 1 < times.length) {
            long e = times[i + 1] - offsetMs;
            if (e > times[i] - offsetMs) {
                return e;
            }
        }
        return times[i] - offsetMs + 6000L;
    }

    static Lyric parse(String text) {
        if (text == null) {
            return null;
        }
        text = text.trim();
        if (text.isEmpty() || text.length() > 200000) {
            return null;
        }
        // 一眼像 LRC 才解析（至少有一个 [数字:数字] 标签）
        if (text.indexOf('[') < 0 || text.indexOf(':') < 0) {
            return null;
        }

        long offset = 0;
        Matcher om = OFFSET.matcher(text);
        if (om.find()) {
            try {
                offset = Long.parseLong(om.group(1));
            } catch (Throwable ignored) {
            }
        }

        TreeMap<Long, String> map = new TreeMap<Long, String>();
        String[] rows = text.split("\\r?\\n");
        for (int r = 0; r < rows.length; r++) {
            String raw = rows[r];
            if (raw == null || raw.isEmpty()) {
                continue;
            }
            Matcher m = TAG.matcher(raw);
            List<Long> lineTimes = new ArrayList<Long>();
            int end = 0;
            while (m.find()) {
                long mm;
                long ss;
                long frac = 0;
                try {
                    mm = Long.parseLong(m.group(1));
                    ss = Long.parseLong(m.group(2));
                    String f = m.group(3);
                    if (f != null && f.length() > 0) {
                        if (f.length() == 1) {
                            frac = Long.parseLong(f) * 100;
                        } else if (f.length() == 2) {
                            frac = Long.parseLong(f) * 10;
                        } else {
                            frac = Long.parseLong(f.substring(0, 3));
                        }
                    }
                } catch (Throwable t) {
                    continue;
                }
                lineTimes.add(mm * 60000L + ss * 1000L + frac);
                end = m.end();
            }
            if (lineTimes.isEmpty()) {
                continue;
            }
            String content = raw.substring(end).trim();
            if (content.isEmpty()) {
                continue;
            }
            for (int i = 0; i < lineTimes.size(); i++) {
                map.put(lineTimes.get(i), content);
            }
        }
        if (map.isEmpty()) {
            return null;
        }
        int n = map.size();
        long[] times = new long[n];
        String[] lines = new String[n];
        int i = 0;
        for (java.util.Map.Entry<Long, String> e : map.entrySet()) {
            times[i] = e.getKey();
            lines[i] = e.getValue();
            i++;
        }
        return new Lyric(times, lines, offset);
    }
}
