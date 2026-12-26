package com.miunlock.app.service

/** Дозвіл може зникнути між перевіркою і викликом AlarmManager. */
internal object AlarmPlan {
    fun schedule(
        times: List<Long>,
        allowed: Boolean,
        exact: (Int, Long) -> Unit,
        approximate: (Int, Long) -> Unit,
        rejected: (SecurityException) -> Unit,
    ): Boolean {
        var precise = allowed
        times.forEachIndexed { index, time ->
            if (precise) {
                try {
                    exact(index, time)
                    return@forEachIndexed
                } catch (e: SecurityException) {
                    precise = false
                    rejected(e)
                }
            }
            approximate(index, time)
        }
        return precise && times.isNotEmpty()
    }
}
