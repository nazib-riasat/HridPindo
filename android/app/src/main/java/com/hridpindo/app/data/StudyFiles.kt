package com.hridpindo.app.data

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Android file-system half of the study export: the CSV CONTENT comes from the
 * shared StudyCsv (one format for Android + iOS); this just names and writes
 * the files into the app-private study dir the manifest FileProvider shares.
 */
object StudyFiles {
    /** Writes both session files into [dir] (created if needed). Returns them grid-first. */
    fun write(dir: File, meta: StudyMeta, grid: List<StudyGrid.RowOut>, ppg: List<PpgRawRow>): List<File> {
        dir.mkdirs()
        val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val stem = StudyCsv.fileStem(meta, ts)
        val gridFile = File(dir, "${stem}_grid.csv").apply { writeText(StudyCsv.gridCsv(meta, grid)) }
        val ppgFile = File(dir, "${stem}_ppg.csv").apply { writeText(StudyCsv.ppgCsv(meta, ppg)) }
        return listOf(gridFile, ppgFile)
    }
}
