package al.udhembare.auto.ev

import al.udhembare.auto.Geo
import al.udhembare.auto.Station
import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

enum class TelemetrySource(val label: String) {
    MANUAL("Manual"),
    ESTIMATED("Vlerësim"),
    OBD_BT("OBD-II Live"),
}

enum class ObdProfile(val id: String, val label: String, val socPid: String, val tempPid: String, val powerPid: String) {
    GENERIC_EV("generic", "OBD EV Gjeneral (01 5B)", "015B", "0105", "0110"),
    AUDI_VW_MEB("audi_vw", "Audi e-tron / VW ID (UDS)", "22028C", "222A0B", "221E3B"),
    HYUNDAI_KIA_EGMP("hyundai_kia", "Hyundai / Kia EV", "220105", "220101", "220101");

    companion object {
        fun fromId(id: String?): ObdProfile = entries.firstOrNull { it.id == id } ?: AUDI_VW_MEB
    }
}

data class TelemetrySnapshot(
    val socPercent: Double,
    val liveConsumptionKwhPer100Km: Double,
    val batteryTempC: Double? = null,
    val ambientTempC: Double? = null,
    val powerKw: Double? = null,
    val source: TelemetrySource = TelemetrySource.ESTIMATED,
    val connectedDeviceName: String? = null,
    val statusText: String = "Pa lidhje OBD-II",
    val updatedAtMs: Long = System.currentTimeMillis(),
)

data class PairedObdDevice(val name: String, val address: String)

data class ReachabilityResult(
    val targetLabel: String,
    val targetStation: Station?,
    val distanceToTargetKm: Double,
    val predictedArrivalSoc: Double,
    val reachable: Boolean,
    val suggestedReplacement: Station? = null,
    val suggestedArrivalSoc: Double? = null,
    val suggestedDistanceKm: Double? = null,
    val message: String,
)

/**
 * Audi e-tron Route Planner-style real-time reachability evaluator.
 * Uses live battery SoC%, live consumption (kWh/100km), and route corridor stations ahead
 * to warn and propose a closer reachable charger if the planned stop/destination cannot be reached.
 */
object AdaptivePlanner {
    fun evaluate(
        progressKm: Double,
        totalRouteKm: Double,
        journey: PlannedJourney?,
        corridorStations: List<Station>,
        vehicle: VehicleProfile,
        liveSocPercent: Double,
        liveConsumptionKwhPer100Km: Double,
        ambientTempC: Double? = null,
    ): ReachabilityResult {
        val safeCons = liveConsumptionKwhPer100Km.coerceIn(6.0, 60.0)
        val effectiveProfile = vehicle.copy(
            socPercent = liveSocPercent.coerceIn(0.0, 100.0),
            consumptionKwhPer100Km = safeCons,
            temperatureC = ambientTempC ?: vehicle.temperatureC,
        )

        // Next planned charging stop strictly ahead of current progress, otherwise final destination
        val nextStop = journey?.stops
            ?.filter { it.station.along() && it.station.progressKm() > progressKm + 0.5 }
            ?.minByOrNull { it.station.progressKm() }

        val targetKm = nextStop?.station?.progressKm() ?: totalRouteKm
        val distToTarget = max(0.0, targetKm - progressKm)
        val targetLabel = nextStop?.station?.name() ?: journey?.destinationLabel ?: "Destinacioni"
        val usedKwh = EnergyModel.energyForKm(distToTarget, effectiveProfile, 0.0, 0.0, ambientTempC)
        val predictedArrSoc = (liveSocPercent - usedKwh / vehicle.usableKwh * 100.0).coerceIn(0.0, 100.0)

        if (predictedArrSoc >= vehicle.minReservePercent || distToTarget < 1.0) {
            return ReachabilityResult(
                targetLabel = targetLabel,
                targetStation = nextStop?.station,
                distanceToTargetKm = distToTarget,
                predictedArrivalSoc = predictedArrSoc,
                reachable = true,
                message = String.format(
                    Locale.ROOT,
                    "Arrihet te %s me ~%.0f%% bateri",
                    targetLabel,
                    predictedArrSoc,
                ),
            )
        }

        // Not reachable above reserve! Find best reachable EV charger strictly ahead and before target.
        val usableKwhAboveReserve = vehicle.usableKwh * (liveSocPercent - vehicle.minReservePercent).coerceAtLeast(0.0) / 100.0
        val safeMaxRangeKm = if (safeCons > 0) usableKwhAboveReserve / safeCons * 100.0 * 0.96 else 0.0

        val candidateAhead = corridorStations
            .asSequence()
            .filter { it.along() && it.progressKm() > progressKm + 0.8 && it.progressKm() < targetKm - 0.5 }
            .filter { it.id() != nextStop?.station?.id() }
            .mapNotNull { st ->
                val d = st.progressKm() - progressKm
                val kwh = EnergyModel.energyForKm(d, effectiveProfile, 0.0, 0.0, ambientTempC)
                val arrSoc = liveSocPercent - kwh / vehicle.usableKwh * 100.0
                if (arrSoc >= vehicle.minReservePercent - 1.0 && d <= max(safeMaxRangeKm, 12.0)) {
                    val compat = EnergyModel.compatiblePower(st, effectiveProfile)
                    Triple(st, arrSoc, compat?.powerKw ?: st.power())
                } else null
            }
            .sortedWith(
                compareByDescending<Triple<Station, Double, Double>> { it.third >= 50.0 }
                    .thenByDescending { it.third }
                    .thenByDescending { it.first.progressKm() }
            )
            .firstOrNull()

        val msg = if (candidateAhead != null) {
            String.format(
                Locale.ROOT,
                "Nuk arrihet te %s (~%.0f%%). Propozim: %s (%.0f km · ~%.0f%%)",
                targetLabel,
                predictedArrSoc,
                candidateAhead.first.name(),
                candidateAhead.first.progressKm() - progressKm,
                candidateAhead.second,
            )
        } else {
            String.format(
                Locale.ROOT,
                "Kujdes: me konsumin %.1f kWh/100km arrihet te %s me ~%.0f%%. Ul shpejtësinë ose kërko karikues më afër.",
                safeCons,
                targetLabel,
                predictedArrSoc,
            )
        }

        return ReachabilityResult(
            targetLabel = targetLabel,
            targetStation = nextStop?.station,
            distanceToTargetKm = distToTarget,
            predictedArrivalSoc = predictedArrSoc,
            reachable = false,
            suggestedReplacement = candidateAhead?.first,
            suggestedArrivalSoc = candidateAhead?.second,
            suggestedDistanceKm = candidateAhead?.first?.let { max(0.0, it.progressKm() - progressKm) },
            message = msg,
        )
    }

    /** Parse ELM327 hex response bytes for SoC (015B standard or 22xxxx UDS). */
    fun parseObdSoc(rawResponse: String, profile: ObdProfile): Double? {
        val clean = rawResponse.replace("\\s+".toRegex(), "").uppercase(Locale.ROOT)
        if (clean.contains("NODATA") || clean.contains("ERROR") || clean.length < 6) return null
        return runCatching {
            when (profile) {
                ObdProfile.GENERIC_EV -> {
                    val idx = clean.indexOf("415B")
                    if (idx >= 0 && clean.length >= idx + 6) {
                        val b = clean.substring(idx + 4, idx + 6).toInt(16)
                        (b * 100.0 / 255.0).coerceIn(0.0, 100.0)
                    } else null
                }
                ObdProfile.AUDI_VW_MEB -> {
                    val idx = clean.indexOf("62028C")
                    if (idx >= 0 && clean.length >= idx + 8) {
                        val b = clean.substring(idx + 6, idx + 8).toInt(16)
                        (b / 2.5).coerceIn(0.0, 100.0)
                    } else null
                }
                ObdProfile.HYUNDAI_KIA_EGMP -> {
                    val idx = clean.indexOf("620105")
                    if (idx >= 0 && clean.length >= idx + 70) {
                        val b = clean.substring(idx + 68, idx + 70).toInt(16)
                        (b / 2.0).coerceIn(0.0, 100.0)
                    } else null
                }
            }
        }.getOrNull()
    }
}

/** Classic Bluetooth SPP ELM327 reader for OBD-II EV adapters (e.g. vLinker / OBDLink / ELM327). */
class ObdBluetoothManager(private val context: Context) {
    private val sppUuid: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private var socket: BluetoothSocket? = null
    private var pollJob: Job? = null

    private val _state = MutableStateFlow<TelemetrySnapshot?>(null)
    val state: StateFlow<TelemetrySnapshot?> = _state.asStateFlow()

    fun hasPermission(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    } else true

    @SuppressLint("MissingPermission")
    fun pairedDevices(): List<PairedObdDevice> {
        if (!hasPermission()) return emptyList()
        val adapter: BluetoothAdapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
            ?: return emptyList()
        if (!adapter.isEnabled) return emptyList()
        return runCatching {
            adapter.bondedDevices
                .orEmpty()
                .map { PairedObdDevice(it.name ?: "OBD-II", it.address) }
                .sortedByDescending {
                    val n = it.name.lowercase(Locale.ROOT)
                    n.contains("obd") || n.contains("vlink") || n.contains("elm") || n.contains("icar")
                }
        }.getOrDefault(emptyList())
    }

    @SuppressLint("MissingPermission")
    suspend fun connectAndPoll(
        address: String,
        profile: ObdProfile,
        fallbackSoc: Double,
        fallbackCons: Double,
        onReading: (TelemetrySnapshot) -> Unit,
    ) = withContext(Dispatchers.IO) {
        disconnect()
        if (!hasPermission()) {
            onReading(
                TelemetrySnapshot(
                    socPercent = fallbackSoc,
                    liveConsumptionKwhPer100Km = fallbackCons,
                    source = TelemetrySource.ESTIMATED,
                    statusText = "Jep lejen Bluetooth për OBD-II.",
                )
            )
            return@withContext
        }
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
            ?: run {
                onReading(TelemetrySnapshot(fallbackSoc, fallbackCons, statusText = "Bluetooth nuk gjendet."))
                return@withContext
            }
        runCatching {
            val device: BluetoothDevice = adapter.getRemoteDevice(address)
            val sock = device.createRfcommSocketToServiceRecord(sppUuid)
            sock.connect()
            socket = sock
            val input = sock.inputStream
            val output = sock.outputStream
            sendCmd(output, input, "ATZ")
            delay(350)
            sendCmd(output, input, "ATE0")
            sendCmd(output, input, "ATL0")
            sendCmd(output, input, "ATSP0")

            while (isActive && sock.isConnected) {
                val rawSoc = sendCmd(output, input, profile.socPid)
                val parsedSoc = AdaptivePlanner.parseObdSoc(rawSoc, profile)
                val snap = TelemetrySnapshot(
                    socPercent = parsedSoc ?: fallbackSoc,
                    liveConsumptionKwhPer100Km = fallbackCons,
                    source = if (parsedSoc != null) TelemetrySource.OBD_BT else TelemetrySource.ESTIMATED,
                    connectedDeviceName = device.name ?: "OBD-II",
                    statusText = if (parsedSoc != null) {
                        "OBD-II Live · ${parsedSoc.roundToInt()}%"
                    } else {
                        "I lidhur (${device.name ?: "OBD-II"}) · PID pa përgjigje"
                    },
                    updatedAtMs = System.currentTimeMillis(),
                )
                _state.value = snap
                onReading(snap)
                delay(4000L)
            }
        }.onFailure { e ->
            onReading(
                TelemetrySnapshot(
                    socPercent = fallbackSoc,
                    liveConsumptionKwhPer100Km = fallbackCons,
                    source = TelemetrySource.ESTIMATED,
                    statusText = "Lidhja OBD-II dështoi: ${e.message ?: "kontrollo adapterin"}",
                )
            )
            disconnect()
        }
    }

    private fun sendCmd(out: OutputStream, input: InputStream, cmd: String): String {
        out.write("$cmd\r".toByteArray(Charsets.US_ASCII))
        out.flush()
        val buf = ByteArray(256)
        val sb = StringBuilder()
        val deadline = System.currentTimeMillis() + 1800L
        while (System.currentTimeMillis() < deadline) {
            if (input.available() > 0) {
                val n = input.read(buf)
                if (n <= 0) break
                val chunk = String(buf, 0, n, Charsets.US_ASCII)
                sb.append(chunk)
                if (chunk.contains('>')) break
            } else {
                Thread.sleep(40)
            }
        }
        return sb.toString()
    }

    fun disconnect() {
        pollJob?.cancel()
        pollJob = null
        runCatching { socket?.close() }
        socket = null
    }
}
