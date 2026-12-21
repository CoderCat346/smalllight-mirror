package page.farba.smalllight.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import page.farba.smalllight.core.AccessReport
import page.farba.smalllight.core.AppReport
import page.farba.smalllight.core.CompressionMode
import page.farba.smalllight.core.DeviceReport
import page.farba.smalllight.core.MediaCandidate
import page.farba.smalllight.core.MediaKind
import page.farba.smalllight.core.Planner
import page.farba.smalllight.core.Policy
import page.farba.smalllight.core.ReportJson
import page.farba.smalllight.core.ReportMarkdown
import page.farba.smalllight.core.ReportModel
import page.farba.smalllight.core.SelfCheckReport
import java.io.File
import java.util.UUID

/**
 * Builds and writes diagnostics reports under
 * `Documents/Small Light/reports/smalllight-report-*.{md,json}` (ADR 0016).
 * Both files render the same [ReportModel]; there is no telemetry.
 */
class DiagnosticsReporter(private val context: Context) {

    sealed interface GenerateResult {
        data class Success(
            val markdownPath: String,
            val jsonPath: String,
            val model: ReportModel,
        ) : GenerateResult

        data class Failure(val message: String) : GenerateResult
    }

    fun buildModel(nowMillis: Long = System.currentTimeMillis()): ReportModel {
        val snapshot = DiagnosticsRecorder.snapshot()
        val packageName = context.packageName
        val packageInfo = try {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(packageName, 0)
        } catch (_: Exception) {
            null
        }
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageInfo?.longVersionCode ?: 0L
        } else {
            @Suppress("DEPRECATION")
            (packageInfo?.versionCode ?: 0).toLong()
        }
        val app = AppReport(
            packageName = packageName,
            versionName = packageInfo?.versionName ?: "unknown",
            versionCode = versionCode,
        )
        val device = DeviceReport(
            manufacturer = Build.MANUFACTURER ?: "unknown",
            model = Build.MODEL ?: "unknown",
            sdkInt = Build.VERSION.SDK_INT,
            release = Build.VERSION.RELEASE ?: "unknown",
            abis = Build.SUPPORTED_ABIS?.toList() ?: emptyList(),
        )
        val accessState = StorageAccess.state(context)
        val allFiles = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            Environment.isExternalStorageManager()
        val legacyRead = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_EXTERNAL_STORAGE,
        ) == PackageManager.PERMISSION_GRANTED
        val legacyWrite = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
        ) == PackageManager.PERMISSION_GRANTED
        val notifications = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        val access = AccessReport(
            storageState = accessState.name,
            allFiles = allFiles,
            legacyRead = legacyRead,
            legacyWrite = legacyWrite,
            notificationsGranted = notifications,
        )
        return ReportModel(
            reportId = LocalFiles.timestamp(nowMillis),
            generatedAt = LocalFiles.isoNow(nowMillis),
            app = app,
            device = device,
            access = access,
            plan = snapshot.plan,
            runs = snapshot.runs,
            selfChecks = snapshot.selfChecks,
            exceptions = snapshot.exceptions,
        )
    }

    suspend fun generate(nowMillis: Long = System.currentTimeMillis()): GenerateResult =
        withContext(Dispatchers.IO) {
            try {
                val model = buildModel(nowMillis)
                val baseName = "smalllight-report-${model.reportId}"
                val reportsDir = LocalFiles.reportsDir()
                val markdownFile = File(reportsDir, "$baseName.md")
                val jsonFile = File(reportsDir, "$baseName.json")
                LocalFiles.writeTextAtomic(jsonFile, ReportJson.encode(model))
                LocalFiles.writeTextAtomic(markdownFile, ReportMarkdown.render(model))
                GenerateResult.Success(
                    markdownPath = markdownFile.absolutePath,
                    jsonPath = jsonFile.absolutePath,
                    model = model,
                )
            } catch (e: Exception) {
                DiagnosticsRecorder.recordTopException("diagnostics_report", e)
                GenerateResult.Failure(e.message ?: "Could not write the diagnostics report")
            }
        }

    suspend fun runSelfChecks(): List<SelfCheckReport> = withContext(Dispatchers.IO) {
        val checks = ArrayList<SelfCheckReport>()

        val accessState = StorageAccess.state(context)
        checks += SelfCheckReport(
            name = "storage_access",
            passed = StorageAccess.isGranted(context),
            detail = "Storage state: ${accessState.name}",
        )

        val plannerOk = try {
            val policy = Policy.forMode(CompressionMode.SpaceSaver, Build.VERSION.SDK_INT)
            val candidate = MediaCandidate(
                id = 1,
                path = "/self-check/photo.jpg",
                displayName = "photo.jpg",
                sizeBytes = 4L * 1024L * 1024L,
                kind = MediaKind.Image,
                mimeType = "image/jpeg",
                dateModifiedSeconds = 1_700_000_000L,
                width = 4032,
                height = 3024,
                durationMs = 0L,
            )
            val plan = Planner().plan(listOf(candidate), policy)
            plan.scannedCount == 1 &&
                plan.eligible.size == 1 &&
                plan.estimatedSavingsBytes > 0L
        } catch (_: Exception) {
            false
        }
        checks += SelfCheckReport(
            name = "planner_savings_sanity",
            passed = plannerOk,
            detail = if (plannerOk) "Planner estimates positive savings for a 4 MB photo" else "Planner estimate was empty or failed",
        )

        val modelBytes = try {
            context.assets.open(MODEL_ASSET).use { input ->
                var total = 0L
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                }
                total
            }
        } catch (_: Exception) {
            -1L
        }
        val modelOk = modelBytes == EXPECTED_MODEL_BYTES
        checks += SelfCheckReport(
            name = "bundled_big_light_model",
            passed = modelOk,
            detail = if (modelOk) {
                "Model asset $MODEL_ASSET present ($modelBytes bytes)"
            } else {
                "Expected $EXPECTED_MODEL_BYTES bytes in $MODEL_ASSET, found $modelBytes"
            },
        )

        val outputOk = try {
            val dir = LocalFiles.reportsDir()
            val probe = File(dir, ".self-check-${UUID.randomUUID()}.tmp")
            LocalFiles.writeTextAtomic(probe, "smalllight self-check")
            val readBack = probe.readText()
            probe.delete()
            readBack == "smalllight self-check"
        } catch (_: Exception) {
            false
        }
        checks += SelfCheckReport(
            name = "output_folder_writable",
            passed = outputOk,
            detail = if (outputOk) {
                "Wrote and removed a probe in ${LocalFiles.reportsDir().absolutePath}"
            } else {
                "Could not write under ${LocalFiles.reportsDir().absolutePath}"
            },
        )

        val noInternet = try {
            @Suppress("DEPRECATION")
            val info = context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_PERMISSIONS,
            )
            val permissions = info.requestedPermissions?.toSet() ?: emptySet()
            Manifest.permission.INTERNET !in permissions
        } catch (_: Exception) {
            false
        }
        checks += SelfCheckReport(
            name = "no_internet_permission",
            passed = noInternet,
            detail = if (noInternet) {
                "INTERNET permission is not declared"
            } else {
                "INTERNET permission is declared or the manifest could not be read"
            },
        )

        DiagnosticsRecorder.recordSelfChecks(checks)
        checks
    }

    companion object {
        private const val MODEL_ASSET = "models/Sensifai_Enhancement_TFLite.tflite"
        private const val EXPECTED_MODEL_BYTES = 199_952L

        suspend fun autoSaveIfEnabled(context: Context) {
            if (!DeveloperSettings.isDeveloperMode(context)) return
            if (!DeveloperSettings.isAutoSaveReports(context)) return
            DiagnosticsReporter(context.applicationContext).generate()
        }
    }
}
