package com.example.engine

import kotlinx.coroutines.delay

/**
 * Shared thread-safe token-bucket rate limiter so concurrent single-stream,
 * multipart, and HLS/DASH segment transfers accurately respect global KB/s caps.
 */
class TokenBucketRateLimiter {
  private val lock = Any()
  private var availableTokens: Double = 0.0
  private var lastRefillNs: Long = System.nanoTime()
  private var lastLimitKbps: Int = 0

  suspend fun acquire(bytes: Int, limitKbps: Int) {
    if (limitKbps <= 0 || bytes <= 0) return
    val waitMs = reserveWaitMillis(bytes, limitKbps)
    if (waitMs > 0L) {
      delay(waitMs)
    }
  }

  internal fun reserveWaitMillis(bytes: Int, limitKbps: Int, nowNs: Long = System.nanoTime()): Long {
    if (limitKbps <= 0 || bytes <= 0) return 0L
    val bytesPerSec = limitKbps.toDouble() * 1024.0
    // Allow small burst (~250ms or 128KB minimum) so TCP reads remain smooth
    val maxBurst = maxOf(bytesPerSec * 0.25, 131_072.0)

    synchronized(lock) {
      if (lastLimitKbps != limitKbps) {
        lastLimitKbps = limitKbps
        availableTokens = availableTokens.coerceAtMost(maxBurst)
        lastRefillNs = nowNs
      } else {
        val elapsedSec = ((nowNs - lastRefillNs).coerceAtLeast(0L)) / 1_000_000_000.0
        if (elapsedSec > 0.0) {
          availableTokens = (availableTokens + elapsedSec * bytesPerSec).coerceAtMost(maxBurst)
          lastRefillNs = nowNs
        }
      }

      availableTokens -= bytes.toDouble()
      if (availableTokens >= 0.0) {
        return 0L
      }
      val deficit = -availableTokens
      val waitMs = ((deficit / bytesPerSec) * 1000.0).toLong().coerceIn(1L, 1000L)
      return waitMs
    }
  }

  fun reset() {
    synchronized(lock) {
      availableTokens = 0.0
      lastRefillNs = System.nanoTime()
      lastLimitKbps = 0
    }
  }
}
