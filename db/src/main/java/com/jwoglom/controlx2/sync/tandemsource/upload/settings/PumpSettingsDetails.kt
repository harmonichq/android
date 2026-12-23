package com.jwoglom.controlx2.sync.tandemsource.upload.settings

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.jwoglom.controlx2.sync.tandemsource.upload.UploadPumpReads
import com.jwoglom.pumpx2.pump.messages.models.MinsTime
import com.jwoglom.pumpx2.pump.messages.models.MultiDay
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ControlIQSleepScheduleRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.IDPSegmentRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.IDPSettingsRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ProfileStatusRequest
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQSleepScheduleResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.IDPSegmentResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.IDPSettingsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ProfileStatusResponse

/**
 * The pump's profiles and sleep schedules, read from the pump, in the shape of Tandem Source's
 * `settings.details`: the shape Harmonic's website captured every hour and its engine parses
 * (`ciq_autotune.settings.parse_pump_settings`), in the pump's own units (milliunits, carb ratio
 * times 1000, minutes since midnight).
 */
object PumpSettingsDetails {
    private const val EMPTY_SLOT = 0xFF
    private const val MAX_SEGMENTS = 16

    /** Every profile's settings and segments, the active profile and the sleep schedules, as JSON. */
    suspend fun read(pump: UploadPumpReads): String {
        val status = pump.read<ProfileStatusResponse>(ProfileStatusRequest())
        val profiles = JsonArray()
        status.idpSlotIds.filter { it in 0 until EMPTY_SLOT }.forEach { idp ->
            val settings = pump.read<IDPSettingsResponse>(IDPSettingsRequest(idp))
            require(settings.numberOfProfileSegments in 0..MAX_SEGMENTS) {
                "profile $idp claims ${settings.numberOfProfileSegments} segments"
            }
            val segments = JsonArray()
            (0 until settings.numberOfProfileSegments)
                .map { pump.read<IDPSegmentResponse>(IDPSegmentRequest(idp, it)) }
                .sortedBy { it.profileStartTime }
                .forEach { segments.add(segment(it)) }
            profiles.add(JsonObject().apply {
                addProperty("idp", idp)
                addProperty("name", settings.name)
                addProperty("insulinDuration", settings.insulinDuration)
                addProperty("carbEntry", if (settings.carbEntry) 1 else 0)
                addProperty("maxBolus", settings.maxBolus)
                add("timeDependentSegments", segments)
            })
        }
        val sleep = pump.read<ControlIQSleepScheduleResponse>(ControlIQSleepScheduleRequest())
        return JsonObject().apply {
            add("profiles", JsonObject().apply {
                // The pump puts the active profile's id in slot 0.
                addProperty("activeIdp", status.idpSlot0Id)
                add("profile", profiles)
            })
            add("controlIqSettings", JsonObject().apply {
                listOf(sleep.schedule0, sleep.schedule1, sleep.schedule2, sleep.schedule3).forEachIndexed { i, s ->
                    add("sleepSchedule$i", JsonObject().apply {
                        addProperty("enabled", s.enabled != 0)
                        add("activeDays", JsonArray().apply { days(s).forEach { add(it) } })
                        addProperty("startTime", minutes(s.startTime()))
                        addProperty("endTime", minutes(s.endTime()))
                    })
                }
            })
        }.toString()
    }

    private fun segment(s: IDPSegmentResponse) = JsonObject().apply {
        addProperty("startTime", s.profileStartTime)
        addProperty("basalRate", s.profileBasalRate)
        addProperty("isf", s.profileISF)
        addProperty("carbRatio", s.profileCarbRatio)
        addProperty("targetBg", s.profileTargetBG)
    }

    /**
     * The schedule's days, Monday first. Byte 1 of the schedule is a bitmask, Monday 1 to Sunday 64;
     * PumpX2's own `activeDays()` before 1.9.5 tested `mask % day == 0`, so it read every day as Monday alone.
     */
    private fun days(s: ControlIQSleepScheduleResponse.SleepSchedule): List<String> {
        val mask = s.build()[1].toInt() and 0xFF
        return MultiDay.values().filter { mask and it.id() != 0 }.map { it.name.lowercase().replaceFirstChar(Char::uppercase) }
    }

    private fun minutes(t: MinsTime) = t.hour() * 60 + t.min()
}
