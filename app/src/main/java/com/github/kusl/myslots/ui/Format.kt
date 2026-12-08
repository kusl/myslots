package com.github.kusl.myslots.ui

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** Dates and sizes for people, in the phone's language and time zone. */
object Format {
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.MEDIUM)
    private val dateTime = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM)
    private val full = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.FULL, FormatStyle.MEDIUM)

    /** "14:03:22" today, otherwise "8 Dec 2026, 14:03:22". */
    fun shortTime(millis: Long): String {
        val at = Instant.ofEpochMilli(millis).atZone(zone)
        return if (at.toLocalDate() == LocalDate.now(zone)) at.format(time) else at.format(dateTime)
    }

    fun dateTime(millis: Long): String = Instant.ofEpochMilli(millis).atZone(zone).format(dateTime)

    /** "Tuesday, 8 December 2026, 14:03:22 (America/New_York)". */
    fun fullTime(millis: Long): String =
        try {
            "${Instant.ofEpochMilli(millis).atZone(zone).format(full)} (${zone.id})"
        } catch (_: java.time.DateTimeException) {
            // FULL needs a zone name some locales lack; fall back to the medium form.
            "${dateTime(millis)} (${zone.id})"
        }

    /** ISO 8601 in UTC with milliseconds, as stored. */
    fun utc(millis: Long): String = DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(millis).atOffset(ZoneOffset.UTC).toInstant())

    /** "1.4 MB" of text. */
    fun size(characters: Int): String = when {
        characters < 1_000 -> "$characters characters"
        characters < 1_000_000 -> String.format(Locale.getDefault(), "%.0f KB", characters / 1_000.0)
        else -> String.format(Locale.getDefault(), "%.1f MB", characters / 1_000_000.0)
    }
}
