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
                next ? getString(R.string.tile_spoof_enabled_toast, PrefsHelper.getSpoofPackage(this)) : getString(R.string.tile_spoof_disabled_toast),
                Toast.LENGTH_SHORT
        ).show();
    }

    private void syncTile() {
        Tile tile = getQsTile();
        if (tile == null) return;
        boolean enabled = PrefsHelper.isSpoofEnabled(this);
        tile.setState(enabled ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setLabel(getString(R.string.tile_spoof_toggle));
        if (Build.VERSION.SDK_INT >= 29) {
            tile.setSubtitle(enabled ? PrefsHelper.getSpoofPackage(this) : getString(R.string.tile_spoof_off));
        }
        tile.updateTile();
    }
}
