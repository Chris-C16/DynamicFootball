package com.livematch.island.crests

import android.content.Context
import android.graphics.Bitmap

object CompetitionLogoRepository {

    fun resetMemoryCachesForTests() {
        LeagueLogoRepository.resetMemoryCachesForTests()
    }

    fun getCachedLogoInstant(
        context: Context,
        leagueSlug: String?,
        competitionName: String
    ): Bitmap? = LeagueLogoRepository.getCachedLogoInstant(context, leagueSlug, competitionName)

    suspend fun getOrFetchLogo(
        context: Context,
        leagueSlug: String?,
        competitionName: String,
        logoUrl: String?
    ): Bitmap? = LeagueLogoRepository.getOrFetchLogo(
        context = context,
        leagueSlug = leagueSlug,
        competitionName = competitionName,
        logoUrl = logoUrl
    )
}
