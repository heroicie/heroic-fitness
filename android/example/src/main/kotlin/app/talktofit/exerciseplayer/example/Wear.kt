package app.talktofit.exerciseplayer.example

import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateOf
import app.talktofit.exerciseplayer.ExerciseHat
import app.talktofit.exerciseplayer.ExerciseSex

/** The body every exercise and workout is shown on, and the hat it wears. Kept under "sex" and "hat". */
object Wear {
    val sex = mutableStateOf(ExerciseSex.MALE)
    val hat = mutableStateOf<ExerciseHat?>(null)
    private var prefs: SharedPreferences? = null

    fun load(prefs: SharedPreferences) {
        this.prefs = prefs
        sex.value = ExerciseSex.entries.firstOrNull { it.name == prefs.getString("sex", null) } ?: ExerciseSex.MALE
        hat.value = hatOf(prefs.getString("hat", null))
    }

    fun setSex(value: ExerciseSex) { sex.value = value; prefs?.edit()?.putString("sex", value.name)?.apply() }
    fun setHat(value: ExerciseHat?) { hat.value = value; prefs?.edit()?.putString("hat", value?.name ?: "")?.apply() }

    fun hatOf(name: String?) = ExerciseHat.entries.firstOrNull { it.name == name }
}

val ExerciseHat?.title get() = when (this) {
    null -> "None"
    ExerciseHat.SANTA -> "Santa"
    ExerciseHat.BSJ -> "BSJ"
}
