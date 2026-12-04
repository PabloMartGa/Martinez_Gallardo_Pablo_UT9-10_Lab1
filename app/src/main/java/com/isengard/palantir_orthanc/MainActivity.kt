package com.isengard.palantir_orthanc

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.util.Locale
import kotlin.math.sqrt

// Si el módulo de la aceleración pasa de este valor (m/s²) hay sacudida
private const val UMBRAL_SACUDIDA = 15f

// Tiempo (ms) que se queda la alerta de sacudida en pantalla
private const val DURACION_ALERTA = 1500L

class MainActivity : AppCompatActivity(), SensorEventListener {

    private lateinit var tvEstado: TextView
    private lateinit var btnDesvelar: Button
    private lateinit var btnAjustes: Button
    private lateinit var panelSensores: View
    private lateinit var tvInventario: TextView
    private lateinit var tvAcelerometro: TextView
    private lateinit var tvAlertaSacudida: TextView
    private lateinit var tvProximidad: TextView

    private lateinit var sensorManager: SensorManager
    private var acelerometro: Sensor? = null
    private var proximidad: Sensor? = null

    // Pasa a true cuando el permiso está concedido y el panel está activo
    private var palantirActivo = false

    // Momento de la última sacudida (0 = ninguna todavía)
    private var ultimaSacudida = 0L

    // Lanzador moderno para pedir el permiso de la cámara
    private val lanzadorPermiso = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { concedido: Boolean ->
        if (concedido) {
            activarPalantir()
        } else {
            tvEstado.text = "Permiso DENEGADO. El Palantír sigue cerrado."
            // Si ya no hay explicación que mostrar, el bloqueo es permanente
            if (!ActivityCompat.shouldShowRequestPermissionRationale(
                    this, Manifest.permission.CAMERA
                )
            ) {
                btnAjustes.visibility = View.VISIBLE
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvEstado = findViewById(R.id.tvEstadoPermiso)
        btnDesvelar = findViewById(R.id.btnDesvelar)
        btnAjustes = findViewById(R.id.btnAjustes)
        panelSensores = findViewById(R.id.panelSensores)
        tvInventario = findViewById(R.id.tvInventario)
        tvAcelerometro = findViewById(R.id.tvAcelerometro)
        tvAlertaSacudida = findViewById(R.id.tvAlertaSacudida)
        tvProximidad = findViewById(R.id.tvProximidad)

        // Gestor de sensores del sistema
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager

        // Si el dispositivo no tiene el sensor, devuelve null
        acelerometro = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        proximidad = sensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY)

        btnDesvelar.setOnClickListener {
            comprobarPermiso()
        }

        btnAjustes.setOnClickListener {
            abrirAjustes()
        }
    }

    override fun onResume() {
        super.onResume()
        // Solo registramos los sensores si el panel está activo y el permiso sigue concedido
        if (palantirActivo) {
            if (tienePermiso()) {
                registrarSensores()
            } else {
                // El usuario quitó el permiso desde ajustes
                cerrarPalantir()
            }
        }
    }

    override fun onPause() {
        super.onPause()
        // Se liberan los sensores para no gastar batería en segundo plano
        sensorManager.unregisterListener(this)
    }

    private fun tienePermiso(): Boolean {
        return ContextCompat.checkSelfPermission(
            this, Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
    }

    // Se ejecuta al pulsar "Desvelar el Palantír"
    private fun comprobarPermiso() {
        when {
            // Ya estaba concedido
            tienePermiso() -> activarPalantir()

            // Lo rechazó antes: se explica por qué hace falta
            ActivityCompat.shouldShowRequestPermissionRationale(
                this, Manifest.permission.CAMERA
            ) -> {
                AlertDialog.Builder(this)
                    .setTitle("Permiso necesario")
                    .setMessage("El Palantír necesita acceso a la cámara para poder abrirse.")
                    .setPositiveButton("Aceptar") { _, _ ->
                        lanzadorPermiso.launch(Manifest.permission.CAMERA)
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }

            // Primera vez (o bloqueado): se lanza la solicitud del sistema
            else -> lanzadorPermiso.launch(Manifest.permission.CAMERA)
        }
    }

    private fun abrirAjustes() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
        }
        startActivity(intent)
    }

    private fun activarPalantir() {
        palantirActivo = true
        tvEstado.text = "Permiso CONCEDIDO. El Palantír está abierto."
        btnAjustes.visibility = View.GONE
        panelSensores.visibility = View.VISIBLE

        // Inventario: todos los sensores del dispositivo
        val listaSensores: List<Sensor> = sensorManager.getSensorList(Sensor.TYPE_ALL)
        tvInventario.text = "Sensores detectados: ${listaSensores.size}"
        for (s in listaSensores) {
            Log.d("SENSORES", "Nombre: ${s.name} | Fabricante: ${s.vendor} | Consumo: ${s.power} mA")
        }

        // Mensajes iniciales (o aviso si falta algún sensor)
        if (acelerometro == null) {
            tvAcelerometro.text = "Acelerómetro no disponible en este dispositivo."
        } else {
            tvAcelerometro.text = "Acelerómetro: esperando datos..."
        }
        if (proximidad == null) {
            tvProximidad.text = "Sensor de proximidad no disponible."
        } else {
            tvProximidad.text = "Proximidad: esperando datos..."
        }
        ponerAlertaSacudida(false)

        registrarSensores()
    }

    private fun cerrarPalantir() {
        palantirActivo = false
        panelSensores.visibility = View.GONE
        tvEstado.text = "Permiso retirado. El Palantír se ha cerrado."
    }

    private fun registrarSensores() {
        acelerometro?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
        proximidad?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                val x = event.values[0]
                val y = event.values[1]
                val z = event.values[2]

                // Módulo del vector (en reposo sale ~9.81 por la gravedad)
                val modulo = sqrt(x * x + y * y + z * z)

                tvAcelerometro.text = String.format(
                    Locale.US,
                    "Acelerómetro (m/s²):\nX: %.2f | Y: %.2f | Z: %.2f\nMódulo: %.2f | Precisión: %s",
                    x, y, z, modulo, textoPrecision(event.accuracy)
                )

                // Si supera el umbral, anotamos el momento de la sacudida
                if (modulo > UMBRAL_SACUDIDA) {
                    ultimaSacudida = System.currentTimeMillis()
                }
                val hayAlerta = ultimaSacudida != 0L &&
                        System.currentTimeMillis() - ultimaSacudida < DURACION_ALERTA
                ponerAlertaSacudida(hayAlerta)
            }

            Sensor.TYPE_PROXIMITY -> {
                val distancia = event.values[0]
                val maxRango = event.sensor.maximumRange

                // Hay intruso si la distancia es menor que el rango máximo
                if (distancia < maxRango) {
                    tvProximidad.text = "¡El Ojo te observa! ($distancia cm)"
                    tvProximidad.setTextColor(Color.RED)
                } else {
                    tvProximidad.text = "Proximidad: despejado ($distancia cm)"
                    tvProximidad.setTextColor(Color.parseColor("#2E7D32"))
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // Solo dejamos constancia en el log
        Log.d("SENSORES", "Precisión de ${sensor?.name}: ${textoPrecision(accuracy)}")
    }

    private fun ponerAlertaSacudida(activa: Boolean) {
        if (activa) {
            tvAlertaSacudida.text = "¡SACUDIDA DETECTADA!"
            tvAlertaSacudida.setTextColor(Color.RED)
        } else {
            tvAlertaSacudida.text = "Sin sacudidas"
            tvAlertaSacudida.setTextColor(Color.parseColor("#2E7D32"))
        }
    }

    // Convierte la precisión del sensor en un texto
    private fun textoPrecision(precision: Int): String {
        return when (precision) {
            SensorManager.SENSOR_STATUS_ACCURACY_HIGH -> "alta"
            SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM -> "media"
            SensorManager.SENSOR_STATUS_ACCURACY_LOW -> "baja"
            else -> "no fiable"
        }
    }
}