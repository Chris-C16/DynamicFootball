package com.livematch.island.crests

import com.livematch.island.model.TeamIdentityHelper
import java.text.Normalizer
import java.util.Locale

object TeamAliasRegistry {

    private val aliasMap: Map<String, String> = mapOf(
        // Serie A / Italia
        "inter" to "Inter Milan",
        "inter milan" to "Inter Milan",
        "inter milano" to "Inter Milan",
        "fc inter" to "Inter Milan",
        "internazionale" to "Inter Milan",
        "fc internazionale milano" to "Inter Milan",
        "inter miami" to "Inter Miami",
        "inter miami cf" to "Inter Miami",
        "milan" to "AC Milan",
        "ac milan" to "AC Milan",
        "roma" to "AS Roma",
        "as roma" to "AS Roma",
        "juve" to "Juventus",
        "juventus" to "Juventus",
        "juventus fc" to "Juventus",
        "napoli" to "SSC Napoli",
        "ssc napoli" to "SSC Napoli",
        "lazio" to "SS Lazio",
        "ss lazio" to "SS Lazio",
        "fiorentina" to "ACF Fiorentina",
        "atalanta" to "Atalanta",
        "bologna" to "Bologna",
        "torino" to "Torino",
        "verona" to "Hellas Verona",
        "hellas verona" to "Hellas Verona",
        "udinese" to "Udinese",
        "genoa" to "Genoa",
        "cagliari" to "Cagliari",
        "lecce" to "Lecce",
        "empoli" to "Empoli",
        "parma" to "Parma",
        "como" to "Como",
        "venezia" to "Venezia",
        "monza" to "Monza",
        "sassuolo" to "Sassuolo",
        "palermo" to "Palermo",
        "sampdoria" to "Sampdoria",
        "cremonese" to "Cremonese",
        "pisa" to "Pisa",
        "spezia" to "Spezia",

        // Premier League / Inghilterra
        "man utd" to "Manchester United",
        "man united" to "Manchester United",
        "manchester utd" to "Manchester United",
        "man city" to "Manchester City",
        "manchester city" to "Manchester City",
        "arsenal" to "Arsenal",
        "liverpool" to "Liverpool",
        "chelsea" to "Chelsea",
        "tottenham" to "Tottenham Hotspur",
        "spurs" to "Tottenham Hotspur",
        "newcastle" to "Newcastle United",
        "aston villa" to "Aston Villa",
        "west ham" to "West Ham United",
        "brighton" to "Brighton and Hove Albion",
        "nottingham" to "Nottingham Forest",
        "nottingham forest" to "Nottingham Forest",
        "wolves" to "Wolverhampton Wanderers",
        "wolverhampton" to "Wolverhampton Wanderers",
        "crystal palace" to "Crystal Palace",
        "everton" to "Everton",
        "fulham" to "Fulham",
        "bournemouth" to "AFC Bournemouth",
        "brentford" to "Brentford",
        "leicester" to "Leicester City",
        "leeds" to "Leeds United",

        // La Liga / Spagna
        "barcellona" to "Barcelona",
        "barca" to "Barcelona",
        "barcelona" to "Barcelona",
        "fc barcelona" to "Barcelona",
        "a coruna" to "Deportivo La Coruna",
        "deportivo" to "Deportivo La Coruna",
        "deportivo la coruna" to "Deportivo La Coruna",
        "deportivo de la coruna" to "Deportivo La Coruna",
        "deportivo la coruna sad" to "Deportivo La Coruna",
        "rc deportivo" to "Deportivo La Coruna",
        "real madrid" to "Real Madrid",
        "real madrid cf" to "Real Madrid",
        "atletico madrid" to "Atletico Madrid",
        "atl madrid" to "Atletico Madrid",
        "atletico de madrid" to "Atletico Madrid",
        "club atletico de madrid" to "Atletico Madrid",
        "atlético madrid" to "Atletico Madrid",
        "siviglia" to "Sevilla",
        "sevilla" to "Sevilla",
        "valencia" to "Valencia",
        "villarreal" to "Villarreal",
        "real sociedad" to "Real Sociedad",
        "athletic bilbao" to "Athletic Club",
        "ath bilbao" to "Athletic Club",
        "betis" to "Real Betis",
        "real betis" to "Real Betis",
        "girona" to "Girona",
        "celta vigo" to "Celta Vigo",
        "getafe" to "Getafe",
        "osasuna" to "Osasuna",
        "mallorca" to "Mallorca",
        "maiorca" to "Mallorca",
        "rayo" to "Rayo Vallecano",
        "rayo vallecano" to "Rayo Vallecano",
        "espanyol" to "Espanyol",
        "alaves" to "Alaves",
        "las palmas" to "Las Palmas",
        "leganes" to "Leganes",
        "valladolid" to "Real Valladolid",
        "guidonia" to "Guidonia Montecelio",
        "guidonia montecelio" to "Guidonia Montecelio",
        "campobasso" to "Campobasso",

        // Bundesliga / Germania
        "bayern" to "Bayern Munich",
        "bayern monaco" to "Bayern Munich",
        "bayern munich" to "Bayern Munich",
        "fc bayern munich" to "Bayern Munich",
        "fc bayern munchen" to "Bayern Munich",
        "dortmund" to "Borussia Dortmund",
        "borussia dortmund" to "Borussia Dortmund",
        "leverkusen" to "Bayer Leverkusen",
        "bayer leverkusen" to "Bayer Leverkusen",
        "lipsia" to "RB Leipzig",
        "rb leipzig" to "RB Leipzig",
        "francoforte" to "Eintracht Frankfurt",
        "eintracht francoforte" to "Eintracht Frankfurt",
        "stoccarda" to "VfB Stuttgart",
        "stuttgart" to "VfB Stuttgart",
        "wolfsburg" to "VfL Wolfsburg",
        "friburgo" to "SC Freiburg",
        "monchengladbach" to "Borussia Monchengladbach",
        "werder brema" to "Werder Bremen",

        // Ligue 1 / Francia
        "psg" to "Paris Saint-Germain",
        "paris sg" to "Paris Saint-Germain",
        "paris saint germain" to "Paris Saint-Germain",
        "marsiglia" to "Marseille",
        "olympique marsiglia" to "Marseille",
        "lione" to "Lyon",
        "olympique lione" to "Lyon",
        "monaco" to "AS Monaco",
        "as monaco" to "AS Monaco",
        "lilla" to "Lille",
        "lille" to "Lille",
        "nizza" to "Nice",
        "rennes" to "Rennes",
        "lens" to "Lens",
        "brest" to "Brest",

        // Altri campionati europei / Nazionali
        "porto" to "FC Porto",
        "fc porto" to "FC Porto",
        "benfica" to "Benfica",
        "sporting" to "Sporting CP",
        "sporting lisbona" to "Sporting CP",
        "ajax" to "Ajax",
        "psv" to "PSV Eindhoven",
        "feyenoord" to "Feyenoord",
        "celtic" to "Celtic",
        "rangers" to "Rangers",
        "galatasaray" to "Galatasaray",
        "fenerbahce" to "Fenerbahce",
        "stella rossa" to "Red Star Belgrade",
        "dinamo zagabria" to "Dinamo Zagreb",
        "italia" to "Italy",
        "francia" to "France",
        "germania" to "Germany",
        "spagna" to "Spain",
        "inghilterra" to "England",
        "portogallo" to "Portugal",
        "olanda" to "Netherlands",
        "paesi bassi" to "Netherlands",
        "belgio" to "Belgium",
        "croazia" to "Croatia",
        "svizzera" to "Switzerland",
        "brasile" to "Brazil",
        "argentina" to "Argentina"
    )

    private fun normalizeKey(name: String): String {
        return Normalizer.normalize(name.trim().lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
    }

    fun resolveSearchAlias(rawTeamName: String): String {
        val key = normalizeKey(rawTeamName)
        return aliasMap[key] ?: rawTeamName.trim()
    }

    fun canonicalMatchSlug(rawTeamName: String): String {
        val resolved = resolveSearchAlias(rawTeamName)
        return normalizeKey(resolved).replace(' ', '_')
    }

    fun normalizedTokens(rawTeamName: String): List<String> {
        val resolved = resolveSearchAlias(rawTeamName)
        val stopWords = setOf(
            "fc", "cf", "ac", "as", "ss", "ssc", "us", "uc", "cd", "ud",
            "rc", "rcd", "ca", "sc", "sv", "vfb", "vfl", "rb", "fk", "bk",
            "calcio", "club", "de", "del", "la", "el"
        )
        return normalizeKey(resolved)
            .split(' ')
            .filter { it.isNotBlank() && it !in stopWords }
    }

    fun resolveTeamCode(teamName: String, espnAbbreviation: String? = null): String {
        return TeamIdentityHelper.resolvePreferredCode(teamName, espnAbbreviation)
    }

    fun generateTeamCode(teamName: String): String {
        return TeamIdentityHelper.generateTeamCode(teamName)
    }
}
