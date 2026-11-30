package dev.lhpalma.walkerias.diag

import android.app.ActivityManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.location.LocationManager
import android.os.Build
import android.os.PowerManager
import dev.lhpalma.walkerias.BuildConfig
import dev.lhpalma.walkerias.app
import dev.lhpalma.walkerias.data.TrackPoint
import dev.lhpalma.walkerias.domain.regions.Geo
import dev.lhpalma.walkerias.location.Permissions
import dev.lhpalma.walkerias.location.TrackingService
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Um buraco no GPS: muito tempo sem ponto, mas você se deslocou nesse meio-tempo. */
data class GpsGap(val fromMillis: Long, val toMillis: Long, val distM: Double) {
    val minutes get() = ((toMillis - fromMillis) / 60_000).toInt()
}

object GpsGaps {
    /**
     * Buracos de pelo menos [minGapMs] entre dois pontos seguidos que estão a mais de
     * [minDistM] um do outro: o celular andou e o GPS não registrou (tela desligada,
     * economia de bateria, sistema fechou o app). Parado em casa não conta.
     */
    fun of(points: List<TrackPoint>, minGapMs: Long = 5 * 60_000L, minDistM: Double = 250.0): List<GpsGap> =
        points.sortedBy { it.timestamp }.zipWithNext().mapNotNull { (a, b) ->
            val d = Geo.distM(a.lat, a.lon, b.lat, b.lon)
            if (b.timestamp - a.timestamp >= minGapMs && d >= minDistM) GpsGap(a.timestamp, b.timestamp, d) else null
        }
}

/**
 * Registro para depuração, guardado no próprio celular (pasta `files/diag`):
 * - `events.log`: o que o serviço de GPS fez (criado, destruído, reiniciado pelo sistema,
 *   GPS indisponível, buracos), até ~300 KB;
 * - `crash-*.txt`: o erro de cada vez que o app fechou sozinho.
 * "Exportar diagnóstico" nos Ajustes junta tudo com o banco num .zip para mandar.
 */
object Diagnostics {
    private const val DIR = "diag"
    private const val LOG = "events.log"
    private const val MAX_LOG = 300_000L
    private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    private val fileStamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")

    private fun dir(c: Context) = File(c.filesDir, DIR).apply { mkdirs() }
    private fun now() = Instant.now().atZone(ZoneId.systemDefault())

    /** Grava os crashes antes de o app fechar. Chamar no onCreate do Application. */
    fun installCrashHandler(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val sw = StringWriter()
                PrintWriter(sw).use { pw ->
                    pw.println("Walkerias ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                    pw.println("Quando: ${now().format(stamp)}")
                    pw.println("Aparelho: ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                    pw.println("Thread: ${thread.name}")
                    pw.println()
                    error.printStackTrace(pw)
                }
                File(dir(app), "crash-${now().format(fileStamp)}.txt").writeText(sw.toString())
                log(app, "CRASH", "${error.javaClass.name}: ${error.message}")
            }
            previous?.uncaughtException(thread, error)
        }
    }

    @Synchronized
    fun log(context: Context, tag: String, msg: String) {
        runCatching {
            val f = File(dir(context), LOG)
            if (f.length() > MAX_LOG) {
                val keep = f.readText().takeLast((MAX_LOG * 2 / 3).toInt())
                f.writeText(keep.substringAfter('\n'))
            }
            f.appendText("${now().format(stamp)} [$tag] $msg\n")
        }
    }

    fun crashes(context: Context): List<File> =
        dir(context).listFiles { f -> f.name.startsWith("crash-") }?.sortedByDescending { it.name }.orEmpty()

    /** Último crash nas últimas [withinMs], para o aviso no HOJE. */
    fun recentCrash(context: Context, withinMs: Long = 24 * 3_600_000L): File? =
        crashes(context).firstOrNull { System.currentTimeMillis() - it.lastModified() <= withinMs }

    /** Resumo do estado do app e do aparelho, em texto. */
    suspend fun status(context: Context): String = withContext(Dispatchers.IO) {
        val s = context.app.settings.current()
        val pm = context.getSystemService(PowerManager::class.java)
        val lm = context.getSystemService(LocationManager::class.java)
        val usage = context.getSystemService(UsageStatsManager::class.java)
        val am = context.getSystemService(ActivityManager::class.java)
        val today = LocalDate.now().toEpochDay()
        val pts = context.app.database.trackDao().pointsOfDay(today)
        val last = context.app.database.trackDao().latest()
        val fmt = DateTimeFormatter.ofPattern("HH:mm:ss")
        fun t(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(fmt)
        buildString {
            appendLine("Walkerias ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · gerado ${now().format(stamp)}")
            appendLine("Aparelho: ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine()
            appendLine("== Gravação")
            appendLine("Ligada nos ajustes: ${s.trackingEnabled}")
            appendLine("Serviço rodando agora: ${TrackingService.running}")
            appendLine("Intervalo: ${s.intervalSeconds} s · só em movimento: ${s.onlyWhenMoving}")
            appendLine("GPS disponível (último aviso do sistema): ${TrackingService.gpsAvailable}")
            appendLine("Último ponto: ${last?.let { "${t(it.timestamp)} (há ${(System.currentTimeMillis() - it.timestamp) / 60_000} min) ±${it.accuracy.toInt()} m" } ?: "nenhum"}")
            appendLine("Pontos hoje: ${pts.size}")
            val gaps = GpsGaps.of(pts)
            appendLine("Buracos no GPS hoje: ${gaps.size}")
            gaps.forEach { appendLine("  ${t(it.fromMillis)} → ${t(it.toMillis)} · ${it.minutes} min · ${it.distM.toInt()} m") }
            val acc = pts.map { it.accuracy }.sorted()
            if (acc.isNotEmpty()) appendLine("Precisão hoje: mediana ±${acc[acc.size / 2].toInt()} m · ${pts.count { it.accuracy > 40 }} pontos piores que 40 m")
            appendLine()
            appendLine("== Bateria e sistema")
            appendLine("Fora da otimização de bateria: ${Permissions.ignoresBatteryOptimizations(context)}")
            appendLine("Modo economia de energia: ${pm.isPowerSaveMode}")
            appendLine("Soneca (Doze) agora: ${pm.isDeviceIdleMode}")
            appendLine("Grupo de espera do app (standby bucket): ${runCatching { usage.appStandbyBucket }.getOrNull()} (10 ativo, 20 uso frequente, 30 frequente, 40 raro, 45 restrito)")
            appendLine("Segundo plano restrito pelo usuário: ${runCatching { am.isBackgroundRestricted }.getOrNull()}")
            appendLine("Localização do celular ligada: ${runCatching { lm.isLocationEnabled }.getOrNull()}")
            appendLine()
            appendLine("== Permissões")
            appendLine("Localização precisa: ${Permissions.hasFine(context)} · segundo plano: ${Permissions.hasBackground(context)}")
            appendLine("Notificações: ${Permissions.hasNotifications(context)} · sensores de movimento: ${Permissions.hasActivity(context)}")
            appendLine()
            appendLine("== Crashes guardados: ${crashes(context).size}")
            crashes(context).take(10).forEach { appendLine("  ${it.name}: ${it.readLines().drop(5).firstOrNull { l -> l.isNotBlank() }.orEmpty().take(160)}") }
        }
    }

    /** Junta status, registro, crashes e o banco num .zip em cache/export. */
    suspend fun export(context: Context): File = withContext(Dispatchers.IO) {
        val db = context.app.database
        // passa o que está no WAL para o arquivo principal antes de copiar
        runCatching { db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(FULL)").use { it.moveToFirst() } }
        val out = File(context.cacheDir, "export").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val zip = File(out, "walkerias-diagnostico-${now().format(fileStamp)}.zip")
        ZipOutputStream(zip.outputStream().buffered()).use { z ->
            fun put(name: String, bytes: ByteArray) { z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry() }
            put("status.txt", status(context).toByteArray())
            dir(context).listFiles()?.forEach { put("diag/${it.name}", it.readBytes()) }
            val dbFile = context.getDatabasePath(db.openHelper.databaseName ?: "walkerias.db")
            if (dbFile.exists()) put("db/${dbFile.name}", dbFile.readBytes())
        }
        log(context, "DIAG", "diagnóstico exportado (${zip.length() / 1024} KB)")
        zip
    }
}
