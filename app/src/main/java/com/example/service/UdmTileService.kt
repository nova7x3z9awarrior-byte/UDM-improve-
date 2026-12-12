package com.example.service

import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import com.example.MainActivity
import com.example.UdmApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@RequiresApi(Build.VERSION_CODES.N)
class UdmTileService : TileService() {

  override fun onStartListening() {
    super.onStartListening()
    val app = applicationContext as? UdmApplication ?: return
    CoroutineScope(Dispatchers.IO).launch {
      val activeCount = app.database.downloadDao().getAllOnce().count { it.status.isActive }
      val tile = qsTile ?: return@launch
      tile.state = if (activeCount > 0) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
      tile.label = if (activeCount > 0) "UDM ($activeCount)" else "UDM"
      tile.updateTile()
    }
  }

  override fun onClick() {
    super.onClick()
    val intent =
      Intent(this, MainActivity::class.java).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      startActivityAndCollapse(
        android.app.PendingIntent.getActivity(
          this,
          0,
          intent,
          android.app.PendingIntent.FLAG_IMMUTABLE
        )
      )
    } else {
      @Suppress("DEPRECATION")
      startActivityAndCollapse(intent)
    }
  }
}
