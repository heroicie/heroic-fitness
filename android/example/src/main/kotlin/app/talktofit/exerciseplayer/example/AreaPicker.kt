package app.talktofit.exerciseplayer.example

fun saveAreas(prefs: android.content.SharedPreferences, areas: List<Area>) =
    prefs.edit().putString("areas", areas.joinToString(",") { it.name }).apply()

fun loadAreas(prefs: android.content.SharedPreferences): List<Area> =
    prefs.getString("areas", "").orEmpty().split(",").mapNotNull { n -> Area.entries.firstOrNull { it.name == n } }
