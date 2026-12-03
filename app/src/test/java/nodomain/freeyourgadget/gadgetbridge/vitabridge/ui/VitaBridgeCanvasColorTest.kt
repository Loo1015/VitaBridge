package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.app.Application
import android.content.res.Configuration
import android.graphics.Color
import android.view.ContextThemeWrapper
import dagger.hilt.internal.GeneratedComponent
import dagger.hilt.internal.GeneratedComponentManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.AppTheme
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.ThemeEntryPoint
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.ThemeRepositoryImpl
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.ThemeSettingsDataSource
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = VitaBridgeCanvasColorTest.ThemeTestApplication::class, qualifiers = "mdpi")
class VitaBridgeCanvasColorTest {
    private val app: ThemeTestApplication get() = RuntimeEnvironment.getApplication() as ThemeTestApplication

    @Test
    fun explicitDarkThemeUsesTheNightTokenFromALightContext() {
        app.setTheme(AppTheme.DARK)
        val light = app.withNightMode(Configuration.UI_MODE_NIGHT_NO)
        val dark = app.withNightMode(Configuration.UI_MODE_NIGHT_YES)
        assertEquals(0xFFF2F5F7.toInt(), light.getColor(R.color.vb_paper))
        assertEquals(0xFF0C1820.toInt(), dark.getColor(R.color.vb_paper))
        assertEquals(dark.getColor(R.color.vb_paper), VitaBridgeUiMode.canvasColor(light))
    }

    @Test
    fun explicitLightThemeUsesTheDayTokenFromADarkContext() {
        app.setTheme(AppTheme.LIGHT, amoledBlack = true)
        val light = app.withNightMode(Configuration.UI_MODE_NIGHT_NO)
        val dark = app.withNightMode(Configuration.UI_MODE_NIGHT_YES)
        assertEquals(light.getColor(R.color.vb_paper), VitaBridgeUiMode.canvasColor(dark))
    }

    @Test
    fun amoledDarkThemeAlwaysUsesBlack() {
        app.setTheme(AppTheme.DARK, amoledBlack = true)
        val light = app.withNightMode(Configuration.UI_MODE_NIGHT_NO)
        assertEquals(Color.BLACK, VitaBridgeUiMode.canvasColor(light))
    }

    @Test
    fun darkThemeSearchBarUsesTheContrastStroke() {
        app.setTheme(AppTheme.DARK)
        val dark = app.withNightMode(Configuration.UI_MODE_NIGHT_YES)
        val context = ContextThemeWrapper(dark, R.style.GadgetbridgeTheme)
        val card = VitaBridgeSearchBar.create(context, "Search").card
        assertEquals(1, card.strokeWidth)
        assertEquals(context.getColor(R.color.vb_hair), card.strokeColorStateList?.defaultColor)
    }

    class ThemeTestApplication : Application(), GeneratedComponentManager<ThemeEntryPoint> {
        private val prefs by lazy { getSharedPreferences("test_theme", MODE_PRIVATE) }
        private val repository by lazy {
            ThemeRepositoryImpl(ThemeSettingsDataSource(prefs), null, CoroutineScope(Dispatchers.Unconfined))
        }

        fun setTheme(theme: AppTheme, amoledBlack: Boolean = false) {
            prefs.edit()
                .putString(ThemeSettingsDataSource.PREF_THEME, theme.value)
                .putBoolean(ThemeSettingsDataSource.PREF_AMOLED_BLACK, amoledBlack)
                .apply()
        }

        fun withNightMode(mode: Int) = createConfigurationContext(Configuration().apply { uiMode = mode })

        override fun generatedComponent(): ThemeEntryPoint = object : ThemeEntryPoint, GeneratedComponent {
            override fun themeRepository() = repository
        }
    }
}
