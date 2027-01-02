package com.harmonichq.android

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.concurrent.thread

/**
 * Send a problem report: the app's debug logs, zipped, offered through Android's share sheet to
 * whoever he picks. Nothing is addressed to anyone: ControlX2's own support email is not used.
 * The logs are scrubbed and zipped off the main thread; the share sheet opens when they are done.
 */
fun shareProblemReport(context: Context) {
    thread(name = "problem-report") {
        val report = problemReport(context)
        ContextCompat.getMainExecutor(context).execute { share(context, report) }
    }
}

private fun share(context: Context, report: File) {
    val uri = FileProvider.getUriForFile(context, context.packageName, report)
    val send = Intent(Intent.ACTION_SEND)
        .setType("application/zip")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_SUBJECT, "Harmonic problem report")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, "Send a problem report").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/**
 * The debug logs ControlX2 writes (`debugLog-*.txt`, as its support bundle lists them), zipped,
 * with secrets taken out on the way:
 * - every value the app stores under a name for a code, secret, password, token, login or
 *   serial, in any of its preferences (the pump's pairing code among them), and the Tandem Source
 *   email and password kept in [tandemSource], the SparkyFitness address and API key kept in
 *   [sparkyFitness], the Claude API key kept in [claude] and the address and key of his records server kept in [records], wherever they appear;
 * - on any line that mentions pair, code or nonce, every token shaped like a 6-digit or a
 *   16-character code, since ControlX2 and the pump library log codes they no longer store
 *   ("Pairing with saved code: …", "PUMP-PAIR(LONG_16CHAR, …)", "JpakeServerNonce=…");
 * - the rest of any line that names a pairing code, secret, nonce, password or token.
 */
internal fun problemReport(context: Context, tandemSource: TandemSourceLogin = TandemSourceLogin.of(context), sparkyFitness: SparkyFitnessLogin = SparkyFitnessLogin.of(context), claude: ClaudeKey = ClaudeKey.of(context), records: RecordsPairing = RecordsPairing.of(context)): File {
    val meals = sparkyFitness.read()
    val paired = records.read()
    val server = paired?.address?.removePrefix("https://")
    val secrets = (storedSecrets(context) + listOfNotNull(tandemSource.state.value.email, tandemSource.password, meals?.key, meals?.server, meals?.server?.substringBefore('/')?.substringBefore(':'), claude.read(), paired?.key, server, server?.substringBefore('/')?.substringBefore(':')))
        .filter { it.length >= 4 }.distinct().sortedByDescending { it.length }
    val logs = context.filesDir.listFiles { f -> f.isFile && f.name.startsWith("debugLog-") && f.name.endsWith(".txt") }
        ?.sortedBy { it.name }.orEmpty()
    val report = File(context.filesDir, "harmonic-problem-report.zip")
    ZipOutputStream(report.outputStream()).use { zip ->
        logs.forEach { log ->
            zip.putNextEntry(ZipEntry(log.name))
            val out = zip.bufferedWriter()
            log.useLines { lines -> lines.forEach { out.write(scrub(it, secrets)); out.newLine() } }
            out.flush()
            zip.closeEntry()
        }
    }
    return report
}

private val SecretName = Regex("code|secret|nonce|password|token|login|email|user|serial|auth", RegexOption.IGNORE_CASE)
private val SecretLine = Regex("pairing.?code|secret|nonce|password|token|authorization|bearer", RegexOption.IGNORE_CASE)
private val CodeLine = Regex("pair|code|nonce", RegexOption.IGNORE_CASE)
private val CodeShaped = Regex("(?<![A-Za-z0-9])([0-9]{6}|[A-Za-z0-9]{16})(?![A-Za-z0-9])")

/** Stored values under a secret's name, longest first so one inside another is still caught. */
private fun storedSecrets(context: Context): List<String> {
    val names = File(context.applicationInfo.dataDir, "shared_prefs").listFiles().orEmpty().map { it.name.removeSuffix(".xml") }
    return names.flatMap { name ->
        context.getSharedPreferences(name, Context.MODE_PRIVATE).all
            .filterKeys { SecretName.containsMatchIn(it) }
            .values.mapNotNull { v -> (v as? String ?: (v as? Number)?.toString())?.takeIf { it.length >= 4 } }
    }.distinct().sortedByDescending { it.length }
}

private fun scrub(line: String, secrets: List<String>): String {
    var out = secrets.fold(line) { l, secret -> l.replace(secret, "[removed]") }
    SecretLine.find(out)?.let { out = out.substring(0, it.range.last + 1) + " [removed]" }
    if (CodeLine.containsMatchIn(out)) out = CodeShaped.replace(out, "[removed]")
    return out
}
