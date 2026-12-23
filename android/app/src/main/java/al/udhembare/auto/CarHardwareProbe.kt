package al.udhembare.auto

import al.udhembare.auto.ev.AppStore
import android.content.Context
import androidx.car.app.CarContext
import androidx.car.app.hardware.CarHardwareManager
import androidx.car.app.hardware.common.CarValue
import androidx.car.app.hardware.common.OnCarDataAvailableListener
import androidx.car.app.hardware.info.CarInfo
import androidx.car.app.hardware.info.EnergyLevel
import androidx.car.app.hardware.info.EnergyProfile
import androidx.car.app.hardware.info.Mileage
import androidx.car.app.hardware.info.Model
import androidx.car.app.hardware.info.Speed
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

/** Snapshot of which live vehicle properties the connected Android Auto head unit actually exposes. */
data class CarHardwareReport(
    val connected: Boolean = false,
    val carAppApiLevel: Int = 0,
    val modelStatus: String = "Pa lidhje me Android Auto",
    val batteryStatus: String = "—",
    val rangeStatus: String = "—",
    val connectorsStatus: String = "—",
    val speedStatus: String = "—",
    val odometerStatus: String = "—",
    val liveBatteryPercent: Double? = null,
    val liveRangeKm: Double? = null,
    val updatedAtMs: Long = 0L,
) {
    fun supportedCount(): Int = listOf(
        modelStatus, batteryStatus, rangeStatus, connectorsStatus, speedStatus, odometerStatus
    ).count { it.startsWith("✓") }

    fun toJson(): JSONObject = JSONObject().apply {
        put("connected", connected)
        put("carAppApiLevel", carAppApiLevel)
        put("modelStatus", modelStatus)
        put("batteryStatus", batteryStatus)
        put("rangeStatus", rangeStatus)
        put("connectorsStatus", connectorsStatus)
        put("speedStatus", speedStatus)
        put("odometerStatus", odometerStatus)
        if (liveBatteryPercent != null) put("liveBatteryPercent", liveBatteryPercent)
        if (liveRangeKm != null) put("liveRangeKm", liveRangeKm)
        put("updatedAtMs", updatedAtMs)
    }

    companion object {
        fun fromJson(j: JSONObject): CarHardwareReport = CarHardwareReport(
            connected = j.optBoolean("connected", false),
            carAppApiLevel = j.optInt("carAppApiLevel", 0),
            modelStatus = j.optString("modelStatus", "Pa lidhje me Android Auto"),
            batteryStatus = j.optString("batteryStatus", "—"),
            rangeStatus = j.optString("rangeStatus", "—"),
            connectorsStatus = j.optString("connectorsStatus", "—"),
            speedStatus = j.optString("speedStatus", "—"),
            odometerStatus = j.optString("odometerStatus", "—"),
            liveBatteryPercent = if (j.has("liveBatteryPercent") && !j.isNull("liveBatteryPercent")) j.optDouble("liveBatteryPercent") else null,
            liveRangeKm = if (j.has("liveRangeKm") && !j.isNull("liveRangeKm")) j.optDouble("liveRangeKm") else null,
            updatedAtMs = j.optLong("updatedAtMs", 0L),
        )

        fun formatStatus(status: Int, valueText: String?): String = when (status) {
            CarValue.STATUS_SUCCESS -> if (!valueText.isNullOrBlank()) "✓ $valueText" else "✓ Mbështetet"
            CarValue.STATUS_UNIMPLEMENTED -> "✕ Nuk jepet nga makina"
            CarValue.STATUS_UNAVAILABLE -> "⚠ Momentalisht e padisponueshme"
            else -> "— E panjohur / pret të dhëna"
        }

        fun formatConnectorCode(code: Int): String = when (code) {
            EnergyProfile.EVCONNECTOR_TYPE_COMBO_2 -> "CCS2"
            EnergyProfile.EVCONNECTOR_TYPE_MENNEKES -> "Type 2"
            EnergyProfile.EVCONNECTOR_TYPE_CHADEMO -> "CHAdeMO"
            EnergyProfile.EVCONNECTOR_TYPE_J1772 -> "Type 1"
            EnergyProfile.EVCONNECTOR_TYPE_COMBO_1 -> "CCS1"
            EnergyProfile.EVCONNECTOR_TYPE_TESLA_SUPERCHARGER -> "Tesla SC"
            EnergyProfile.EVCONNECTOR_TYPE_TESLA_HPWC -> "Tesla"
            else -> "EV"
        }
    }
}

/**
 * Probes androidx.car.app.hardware.info.CarInfo when connected to Android Auto so the driver can see
 * exactly which real-time vehicle fields their car exposes (Model, Battery %, Range, Connectors, Speed, Odometer).
 */
class CarHardwareProbe(
    private val carContext: CarContext,
    private val onReportUpdated: (CarHardwareReport) -> Unit,
) {
    private val store = AppStore(carContext)
    private var carInfo: CarInfo? = null
    private var report = CarHardwareReport(
        connected = true,
        carAppApiLevel = carContext.carAppApiLevel,
        modelStatus = "Duke pyetur makinën…",
        batteryStatus = "Duke pyetur…",
        rangeStatus = "Duke pyetur…",
        connectorsStatus = "Duke pyetur…",
        speedStatus = "Duke pyetur…",
        odometerStatus = "Duke pyetur…",
        updatedAtMs = System.currentTimeMillis(),
    )

    private val energyListener = OnCarDataAvailableListener<EnergyLevel> { data: EnergyLevel ->
        val batt = data.batteryPercent
        val range = data.rangeRemainingMeters
        val battPct = if (batt.status == CarValue.STATUS_SUCCESS) batt.value?.toDouble()?.coerceIn(0.0, 100.0) else null
        val rangeKm = if (range.status == CarValue.STATUS_SUCCESS) range.value?.toDouble()?.div(1000.0) else null
        update {
            copy(
                batteryStatus = CarHardwareReport.formatStatus(
                    batt.status,
                    battPct?.let { String.format(Locale.ROOT, "%.0f%% live", it) },
                ),
                rangeStatus = CarHardwareReport.formatStatus(
                    range.status,
                    rangeKm?.let { String.format(Locale.ROOT, "%.0f km live", it) },
                ),
                liveBatteryPercent = battPct ?: liveBatteryPercent,
                liveRangeKm = rangeKm ?: liveRangeKm,
            )
        }
        // Automatically sync real live battery % into AppStore for Audi-style adaptive planning!
        if (battPct != null) {
            val v = store.vehicleProfile().copy(socPercent = battPct).validated()
            store.saveVehicleProfile(v)
        }
    }

    private val speedListener = OnCarDataAvailableListener<Speed> { data: Speed ->
        val sp = data.displaySpeedMetersPerSecond
        val kmh = if (sp.status == CarValue.STATUS_SUCCESS) sp.value?.toDouble()?.times(3.6) else null
        update {
            copy(
                speedStatus = CarHardwareReport.formatStatus(
                    sp.status,
                    kmh?.let { "${it.roundToInt()} km/h" },
                ),
            )
        }
    }

    private val mileageListener = OnCarDataAvailableListener<Mileage> { data: Mileage ->
        val odo = data.odometerMeters
        val km = if (odo.status == CarValue.STATUS_SUCCESS) odo.value?.toDouble()?.div(1000.0) else null
        update {
            copy(
                odometerStatus = CarHardwareReport.formatStatus(
                    odo.status,
                    km?.let { String.format(Locale.ROOT, "%.0f km", it) },
                ),
            )
        }
    }

    fun start() {
        publish()
        if (carContext.carAppApiLevel < 3) {
            update {
                val msg = "⚠ Kërkon Car App API ≥ 3 (tani API ${carContext.carAppApiLevel})"
                copy(
                    modelStatus = msg,
                    batteryStatus = msg,
                    rangeStatus = msg,
                    connectorsStatus = msg,
                    speedStatus = msg,
                    odometerStatus = msg,
                )
            }
            return
        }
        val exec = ContextCompat.getMainExecutor(carContext)
        val info = runCatching {
            carContext.getCarService(CarHardwareManager::class.java).carInfo
        }.getOrNull() ?: run {
            update {
                copy(
                    modelStatus = "✕ CarHardwareManager nuk ofrohet nga makina",
                    batteryStatus = "✕ Nuk ofrohet",
                    rangeStatus = "✕ Nuk ofrohet",
                    connectorsStatus = "✕ Nuk ofrohet",
                    speedStatus = "✕ Nuk ofrohet",
                    odometerStatus = "✕ Nuk ofrohet",
                )
            }
            return
        }
        carInfo = info

        runCatching {
            info.fetchModel(exec) { m: Model ->
                val make = m.manufacturer.value.orEmpty()
                val name = m.name.value.orEmpty()
                val year = m.year.value?.takeIf { it > 1990 }?.toString().orEmpty()
                val combined = listOf(make, name, year).filter { it.isNotBlank() }.joinToString(" ")
                update {
                    copy(modelStatus = CarHardwareReport.formatStatus(m.name.status, combined.ifBlank { null }))
                }
            }
        }.onFailure { update { copy(modelStatus = "⚠ Gabim / pa leje") } }

        runCatching {
            info.fetchEnergyProfile(exec) { ep: EnergyProfile ->
                val list = ep.evConnectorTypes.value.orEmpty().map { CarHardwareReport.formatConnectorCode(it) }.distinct()
                update {
                    copy(
                        connectorsStatus = CarHardwareReport.formatStatus(
                            ep.evConnectorTypes.status,
                            if (list.isNotEmpty()) list.joinToString(" / ") else null,
                        )
                    )
                }
            }
        }.onFailure { update { copy(connectorsStatus = "⚠ Kërkon lejen CAR_FUEL") } }

        runCatching {
            info.addEnergyLevelListener(exec, energyListener)
        }.onFailure {
            update {
                copy(
                    batteryStatus = "⚠ Kërkon lejen CAR_FUEL",
                    rangeStatus = "⚠ Kërkon lejen CAR_FUEL",
                )
            }
        }

        runCatching {
            info.addSpeedListener(exec, speedListener)
        }.onFailure { update { copy(speedStatus = "⚠ Kërkon lejen CAR_SPEED") } }

        runCatching {
            info.addMileageListener(exec, mileageListener)
        }.onFailure { update { copy(odometerStatus = "⚠ Kërkon lejen CAR_MILEAGE") } }
    }

    fun stop() {
        val info = carInfo ?: return
        runCatching { info.removeEnergyLevelListener(energyListener) }
        runCatching { info.removeSpeedListener(speedListener) }
        runCatching { info.removeMileageListener(mileageListener) }
        carInfo = null
    }

    fun current(): CarHardwareReport = report

    private fun update(transform: CarHardwareReport.() -> CarHardwareReport) {
        report = report.transform().copy(updatedAtMs = System.currentTimeMillis())
        publish()
    }

    private fun publish() {
        store.saveCarHardwareReport(report)
        onReportUpdated(report)
    }
}
