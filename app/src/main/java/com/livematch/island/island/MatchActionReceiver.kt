package com.livematch.island.island

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.livematch.island.engine.MatchStateRepository

class MatchActionReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_SWITCH_MATCH = "com.livematch.island.action.SWITCH_MATCH"
        const val ACTION_CLOSE_MATCH = "com.livematch.island.action.CLOSE_MATCH"
        const val EXTRA_MATCH_ID = "extra_match_id"
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        MatchStateRepository.init(context)
        when (action) {
            ACTION_SWITCH_MATCH -> {
                MatchStateRepository.cycleActiveMatch()
                MatchIslandForegroundService.syncNow(context, forceFloat = false)
            }
            ACTION_CLOSE_MATCH -> {
                val matchId = intent.getStringExtra(EXTRA_MATCH_ID)
                if (!matchId.isNullOrBlank()) {
                    MatchStateRepository.removeMatch(matchId)
                } else {
                    MatchStateRepository.clearAllMatches()
                }
                MatchIslandForegroundService.syncNow(context, forceFloat = false)
            }
        }
    }
}
