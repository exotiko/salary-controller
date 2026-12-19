package br.com.salarycontroller.ui

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Converts a calendar date to the UTC start-of-day milliseconds Material date pickers use. */
fun LocalDate.toUtcMillis(): Long =
    atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

/** Reads a Material date picker selection as a UTC calendar date, avoiding Manaus offset shifts. */
fun utcMillisToLocalDate(millis: Long): LocalDate =
    Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
