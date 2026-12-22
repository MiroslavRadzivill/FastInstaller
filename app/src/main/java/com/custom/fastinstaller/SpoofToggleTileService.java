package com.custom.fastinstaller;

import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.widget.Toast;

public class SpoofToggleTileService extends TileService {

    @Override
    public void onStartListening() {
        super.onStartListening();
        PrefsHelper.initXposedService(this, this::syncTile);
        syncTile();
    }

    @Override
    public void onClick() {
        super.onClick();
        boolean next = !PrefsHelper.isSpoofEnabled(this);
        PrefsHelper.setSpoofEnabled(this, next);
        syncTile();
        Toast.makeText(
                this,
                next ? ("Спуф включён: " + PrefsHelper.getSpoofPackage(this)) : "Спуф источника выключен",
                Toast.LENGTH_SHORT
        ).show();
    }

    private void syncTile() {
        Tile tile = getQsTile();
        if (tile == null) return;
        boolean enabled = PrefsHelper.isSpoofEnabled(this);
        tile.setState(enabled ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setLabel("Спуф Play Store");
        if (Build.VERSION.SDK_INT >= 29) {
            tile.setSubtitle(enabled ? PrefsHelper.getSpoofPackage(this) : "Выкл");
        }
        tile.updateTile();
    }
}
