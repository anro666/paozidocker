package com.c11.dock;

import android.graphics.drawable.Drawable;

/** 一个可启动的应用条目。 */
public final class AppEntry {
    public final String label;
    public final String pkg;
    public final String activity;
    public final Drawable icon;
    /** 装在只读分区（车机自带）。界面上用来打一个淡色标记。 */
    public final boolean fromSystem;
    /** 安装路径前缀，排查用。 */
    public final String sourceDir;

    public AppEntry(String label, String pkg, String activity, Drawable icon,
                    boolean fromSystem, String sourceDir) {
        this.label = label;
        this.pkg = pkg;
        this.activity = activity;
        this.icon = icon;
        this.fromSystem = fromSystem;
        this.sourceDir = sourceDir == null ? "" : sourceDir;
    }

    public String component() {
        return pkg + "/" + activity;
    }

    @Override
    public String toString() {
        return label + " (" + pkg + ")";
    }
}
