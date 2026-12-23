package com.custom.fastinstaller;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

import java.io.File;

public class InstallActionReceiver extends BroadcastReceiver {

    public static final String ACTION_DELETE_APK = "com.custom.fastinstaller.ACTION_DELETE_APK";
    public static final String EXTRA_FILE_PATH = "file_path";
    public static final String EXTRA_NOTIF_ID = "notif_id";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION_DELETE_APK.equals(intent.getAction())) return;

        String path = intent.getStringExtra(EXTRA_FILE_PATH);
        int notifId = intent.getIntExtra(EXTRA_NOTIF_ID, -1);

        if (notifId > 0) {
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(notifId);
        }

        if (path == null || path.isEmpty()) {
            Toast.makeText(context, R.string.action_file_unavailable, Toast.LENGTH_SHORT).show();
            return;
        }

        File file = new File(path);
        if (!file.exists()) {
            Toast.makeText(context, R.string.action_file_already_deleted, Toast.LENGTH_SHORT).show();
            return;
        }

        if (file.delete()) {
            Toast.makeText(context, context.getString(R.string.action_file_deleted, file.getName()), Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(context, R.string.action_file_delete_failed, Toast.LENGTH_SHORT).show();
        }
    }
}
