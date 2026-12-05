package com.schedule.widget;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 开机和应用更新后重新拉起刷新链。
 *
 * AlarmManager 的闹钟在重启后会被清空，应用更新也可能打断链条，
 * 不补这一环小组件就会永久停在最后一帧。
 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context ctx, Intent intent) {
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                || "android.intent.action.QUICKBOOT_POWERON".equals(action)) {
            try {
                TodayWidget.refreshAll(ctx);
            } finally {
                WidgetScheduler.schedule(ctx);
            }
        }
    }
}
