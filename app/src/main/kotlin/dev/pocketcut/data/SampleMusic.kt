package dev.pocketcut.data

import android.content.Context
import android.net.Uri
import androidx.annotation.RawRes
import dev.pocketcut.R
import dev.pocketcut.core.MusicTrack

/** Slugs, not generated Android resource IDs, are persisted in projects. Keep shipped slugs stable. */
internal enum class SampleMusic(val slug: String, val title: String, val style: String, val seconds: Int, @RawRes val audio: Int) {
    LANTERNS("paper-lanterns", "Paper Lanterns", "Mellow keys & brushed drums", 72, R.raw.music_paper_lanterns),
    STEPS("sidewalk-steps", "Sidewalk Steps", "Upbeat plucked synth & bass", 96, R.raw.music_sidewalk_steps),
    DRIFT("blue-hour-drift", "Blue Hour Drift", "Ambient pads & bells", 120, R.raw.music_blue_hour_drift),
    POSTCARDS("cedar-postcards", "Cedar Postcards", "Solo fingerstyle acoustic guitar", 80, R.raw.music_cedar_postcards),
    INTERVALS("intervals-of-light", "Intervals of Light", "Solo contemporary piano", 90, R.raw.music_intervals_of_light),
    HOP("corner-table-hop", "Corner Table Hop", "Upbeat swing jazz quartet", 64, R.raw.music_corner_table_hop);

    fun uri(context: Context): Uri = Uri.Builder().scheme("content").authority("${context.packageName}.samplemusic")
        .appendPath("tracks").appendPath(slug).build()

    fun track(context: Context) = MusicTrack(uri(context).toString(), title, sourceDurationMs = seconds * 1000L)
}
