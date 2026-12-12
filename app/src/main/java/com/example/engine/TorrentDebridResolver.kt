package com.example.engine

import android.content.Context
import com.example.data.UdmSettings
import okhttp3.OkHttpClient

class TorrentDebridResolver(
  private val context: Context,
  private val client: OkHttpClient
) {
  fun hasConfiguredProvider(settings: UdmSettings): Boolean {
    val rd = settings.realDebridTokenEnc.trim()
    val tb = settings.torBoxTokenEnc.trim()
    val ad = settings.allDebridTokenEnc.trim()
    return rd.isNotBlank() || tb.isNotBlank() || ad.isNotBlank()
  }
}
