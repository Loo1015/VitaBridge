/*  Copyright (C) 2024-2025 José Rebelo, a0z

    This file is part of Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.activities.maps

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.Location
import android.os.Bundle
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.viewModels
import androidx.core.view.MenuProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractGBActivity
import nodomain.freeyourgadget.gadgetbridge.databinding.ActivityMapsTrackBinding
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.GPSCoordinate
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.util.kotlin.getParcelableCompat
import nodomain.freeyourgadget.gadgetbridge.util.kotlin.getSerializableCompat
import nodomain.freeyourgadget.gadgetbridge.util.maps.MapsManager
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode
import org.slf4j.LoggerFactory
import java.util.Locale

class MapsTrackActivity : AbstractGBActivity(), MenuProvider {
    private lateinit var binding: ActivityMapsTrackBinding
    private val viewModel: MapsTrackViewModel by viewModels()

    private lateinit var mapsManager: MapsManager
    private var mapValid = true

    private val mReceiver: BroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (MapsSettingsFragment.ACTION_SETTING_CHANGE == intent.action) {
                mapValid = false
                return
            }

            LOG.warn("Unknown action: {}", intent.action)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMapsTrackBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (VitaBridgeUiMode.isEnabled()) {
            setupVitaBridgeMapChrome()
        }

        mapsManager = MapsManager(this, binding.mapView)
        mapsManager.loadMaps()

        val summary = intent.extras?.getSerializableCompat<BaseActivitySummary>("summary")
        if (summary == null) {
            GB.toast(this, "No summary provided", Toast.LENGTH_LONG, GB.ERROR)
            finish()
            return
        }
        val gbDevice = intent.extras?.getParcelableCompat<GBDevice>(GBDevice.EXTRA_DEVICE)
        if (gbDevice == null) {
            GB.toast(this, "No device provided", Toast.LENGTH_LONG, GB.ERROR)
            finish()
            return
        }

        val label = summary.name?.takeIf { it.isNotBlank() }
            ?: ActivityKind.fromCode(summary.activityKind).getLabel(this)
        if (VitaBridgeUiMode.isEnabled()) {
            findViewById<TextView?>(R.id.vb_maps_title)?.text = label
        } else {
            supportActionBar?.title = "${getString(R.string.map)} · $label"
            addMenuProvider(this)
        }

        LocalBroadcastManager.getInstance(this).registerReceiver(mReceiver, IntentFilter().apply {
            addAction(MapsSettingsFragment.ACTION_SETTING_CHANGE)
        })

        viewModel.loadTrackData(summary, gbDevice)

        observeViewModel(summary)
    }

    private fun observeViewModel(summary: BaseActivitySummary) {
        viewModel.trackPoints.observe(this) { points ->
            if (points.isNotEmpty()) {
                mapsManager.setTrack(points)
                if (VitaBridgeUiMode.isEnabled()) {
                    bindSummaryCard(summary, points)
                }
            } else {
                LOG.warn("No track points to display or file was empty.")
            }
        }

        viewModel.isLoading.observe(this) { isLoading ->
            if (VitaBridgeUiMode.isEnabled()) {
                findViewById<View?>(R.id.vb_maps_loading)?.visibility = if (isLoading) View.VISIBLE else View.GONE
            }
        }

        viewModel.error.observe(this) { error ->
            error?.let {
                GB.toast(this, it.localizedMessage, Toast.LENGTH_LONG, GB.ERROR)
            }
        }
    }

    private fun bindSummaryCard(summary: BaseActivitySummary, points: List<GPSCoordinate>) {
        val card = findViewById<View?>(R.id.vb_maps_summary_card) ?: return
        var totalMeters = 0.0
        val out = FloatArray(1)
        for (i in 1 until points.size) {
            val prev = points[i - 1]
            val curr = points[i]
            Location.distanceBetween(prev.latitude, prev.longitude, curr.latitude, curr.longitude, out)
            totalMeters += out[0].toDouble()
        }
        val distKm = totalMeters / 1000.0
        val distText = if (distKm > 0.01) String.format(Locale.US, "%.2f", distKm) else "--"
        val startMs = summary.startTime?.time ?: 0L
        val endMs = summary.endTime?.time ?: 0L
        val durationSec = if (startMs > 0L && endMs > startMs) (endMs - startMs) / 1000L else 0L
        val timeText = if (durationSec > 0L) {
            val h = durationSec / 3600L
            val m = (durationSec % 3600L) / 60L
            val s = durationSec % 60L
            if (h > 0L) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
            else String.format(Locale.US, "%02d:%02d", m, s)
        } else {
            "--"
        }
        val paceText = if (distKm > 0.05 && durationSec > 0L) {
            val paceSec = (durationSec / distKm).toLong()
            String.format(Locale.US, "%d:%02d", paceSec / 60L, paceSec % 60L)
        } else {
            "--"
        }
        findViewById<TextView?>(R.id.vb_maps_summary_dist)?.text = distText
        findViewById<TextView?>(R.id.vb_maps_summary_time)?.text = timeText
        findViewById<TextView?>(R.id.vb_maps_summary_pace)?.text = paceText
        card.visibility = View.VISIBLE
    }

    private fun setupVitaBridgeMapChrome() {
        supportActionBar?.hide()
        setTopShade(null)
        VitaBridgeUiMode.syncSystemBars(this)

        findViewById<View?>(android.R.id.content)?.let { content ->
            ViewCompat.setOnApplyWindowInsetsListener(content) { v, insets ->
                v.setPadding(0, 0, 0, 0)
                insets
            }
        }

        findViewById<View?>(R.id.vb_maps_top_bar)?.let { topBar ->
            val baseStart = topBar.paddingStart
            val baseTop = topBar.paddingTop
            val baseEnd = topBar.paddingEnd
            val baseBottom = topBar.paddingBottom
            ViewCompat.setOnApplyWindowInsetsListener(topBar) { v, insets ->
                val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                v.setPaddingRelative(baseStart + bars.left, baseTop + bars.top, baseEnd + bars.right, baseBottom)
                insets
            }
        }

        findViewById<View?>(R.id.vb_maps_loading)?.let { loading ->
            val lp = loading.layoutParams as? ViewGroup.MarginLayoutParams
            val baseBottom = lp?.bottomMargin ?: VitaBridgeUiMode.dp(this, 20)
            ViewCompat.setOnApplyWindowInsetsListener(loading) { v, insets ->
                val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                (v.layoutParams as? ViewGroup.MarginLayoutParams)?.let { params ->
                    params.bottomMargin = baseBottom + bars.bottom
                    v.layoutParams = params
                }
                insets
            }
        }

        findViewById<View?>(R.id.vb_maps_summary_card)?.let { summaryCard ->
            val lp = summaryCard.layoutParams as? ViewGroup.MarginLayoutParams
            val baseBottom = lp?.bottomMargin ?: VitaBridgeUiMode.dp(this, 20)
            ViewCompat.setOnApplyWindowInsetsListener(summaryCard) { v, insets ->
                val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                (v.layoutParams as? ViewGroup.MarginLayoutParams)?.let { params ->
                    params.bottomMargin = baseBottom + bars.bottom
                    v.layoutParams = params
                }
                insets
            }
        }

        findViewById<View?>(R.id.vb_maps_back)?.let { back ->
            VitaBridgeUiMode.applyRippleForeground(back, 20)
            back.setOnClickListener { finish() }
        }
        findViewById<View?>(R.id.vb_maps_settings)?.let { settings ->
            VitaBridgeUiMode.applyRippleForeground(settings, 20)
            settings.setOnClickListener {
                startActivity(Intent(this, MapsSettingsActivity::class.java))
            }
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> {
                finish()
                true
            }

            else -> super.onOptionsItemSelected(item)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        LocalBroadcastManager.getInstance(this).unregisterReceiver(mReceiver)
        mapsManager.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (!mapValid) {
            mapsManager.reload()
            mapValid = true
        }
    }

    override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
        menuInflater.inflate(R.menu.maps_track_menu, menu)
    }

    override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
        return when (menuItem.itemId) {
            R.id.maps_settings -> {
                val enableIntent = Intent(this, MapsSettingsActivity::class.java)
                startActivity(enableIntent)
                true
            }

            else -> false
        }
    }

    companion object {
        private val LOG = LoggerFactory.getLogger(MapsTrackActivity::class.java)
    }
}
