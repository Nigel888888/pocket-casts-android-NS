package au.com.shiftyjelly.pocketcasts.repositories.learning

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * A compact FSRS-style scheduler mirroring the four grades used by the Pico firmware
 * (Again / Hard / Good / Easy). Kept dependency-free so it can be unit tested easily.
 */
internal object ReviewScheduler {
    private const val MIN_EASE = 1.3f
    private const val MAX_EASE = 3.2f

    data class Schedule(
        val dueAt: Date,
        val intervalDays: Int,
        val repetitions: Int,
        val easeFactor: Float,
    )

    fun schedule(
        repetitions: Int,
        easeFactor: Float,
        intervalDays: Int,
        grade: ReviewGrade,
        now: Date = Date(),
    ): Schedule {
        var ease = when (grade) {
            ReviewGrade.Again -> easeFactor - 0.20f
            ReviewGrade.Hard -> easeFactor - 0.15f
            ReviewGrade.Good -> easeFactor
            ReviewGrade.Easy -> easeFactor + 0.15f
        }
        ease = ease.coerceIn(MIN_EASE, MAX_EASE)

        val nextRepetitions: Int
        val nextInterval: Int
        when {
            grade == ReviewGrade.Again -> {
                nextRepetitions = 0
                nextInterval = 0
            }
            repetitions == 0 -> {
                nextRepetitions = 1
                nextInterval = when (grade) {
                    ReviewGrade.Hard -> 1
                    ReviewGrade.Good -> 1
                    ReviewGrade.Easy -> 4
                    ReviewGrade.Again -> 0
                }
            }
            repetitions == 1 -> {
                nextRepetitions = 2
                nextInterval = when (grade) {
                    ReviewGrade.Hard -> 2
                    ReviewGrade.Good -> 3
                    ReviewGrade.Easy -> 7
                    ReviewGrade.Again -> 0
                }
            }
            else -> {
                nextRepetitions = repetitions + 1
                val base = max(1, intervalDays)
                val multiplier = when (grade) {
                    ReviewGrade.Hard -> 1.2f
                    ReviewGrade.Good -> ease
                    ReviewGrade.Easy -> ease * 1.3f
                    ReviewGrade.Again -> 0f
                }
                nextInterval = min(3650, (base * multiplier).roundToInt())
            }
        }

        val calendar = Calendar.getInstance(Locale.getDefault()).apply {
            time = now
            add(Calendar.DAY_OF_YEAR, max(0, nextInterval))
            if (grade == ReviewGrade.Again) {
                add(Calendar.MINUTE, 10)
            }
        }
        return Schedule(calendar.time, nextInterval, nextRepetitions, ease)
    }
}
