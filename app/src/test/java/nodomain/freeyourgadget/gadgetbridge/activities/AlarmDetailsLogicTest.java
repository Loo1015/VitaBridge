/*  Copyright (C) 2026 VitaBridge contributors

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
package nodomain.freeyourgadget.gadgetbridge.activities;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.time.DayOfWeek;
import java.util.Locale;

import nodomain.freeyourgadget.gadgetbridge.model.Alarm;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;
import nodomain.freeyourgadget.gadgetbridge.util.DateTimeUtils;

/**
 * Pure logic tests for the AlarmDetails UX polish: live repeat summary, default alarm titles and
 * locale-safe narrow weekday labels.
 */
public class AlarmDetailsLogicTest extends TestBase {
    private static final String NORMAL_DEFAULT = "Alarm";
    private static final String SMART_DEFAULT = "Smart wakeup";

    // ---------------------------------------------------------------------------------------
    // formatRepeatSummary
    // ---------------------------------------------------------------------------------------

    @Test
    public void repeatSummaryOnce() {
        assertEquals("Once", AlarmDetails.formatRepeatSummary(getContext(), Alarm.ALARM_ONCE));
    }

    @Test
    public void repeatSummaryDaily() {
        assertEquals("Every day", AlarmDetails.formatRepeatSummary(getContext(), Alarm.ALARM_DAILY));
    }

    @Test
    public void repeatSummaryWeekdays() {
        final int weekdays = Alarm.ALARM_MON | Alarm.ALARM_TUE | Alarm.ALARM_WED | Alarm.ALARM_THU | Alarm.ALARM_FRI;
        assertEquals("Weekdays", AlarmDetails.formatRepeatSummary(getContext(), weekdays));
    }

    @Test
    public void repeatSummaryWeekends() {
        final int weekends = Alarm.ALARM_SAT | Alarm.ALARM_SUN;
        assertEquals("Weekends", AlarmDetails.formatRepeatSummary(getContext(), weekends));
    }

    @Test
    public void repeatSummaryCustomSubsetJoinsShortDayNames() {
        final int monWedFri = Alarm.ALARM_MON | Alarm.ALARM_WED | Alarm.ALARM_FRI;
        assertEquals("Mon, Wed, Fri", AlarmDetails.formatRepeatSummary(getContext(), monWedFri));

        final int tueThu = Alarm.ALARM_TUE | Alarm.ALARM_THU;
        assertEquals("Tue, Thu", AlarmDetails.formatRepeatSummary(getContext(), tueThu));
    }

    // ---------------------------------------------------------------------------------------
    // resolveDefaultTitle / resolveTitleForSave
    // ---------------------------------------------------------------------------------------

    @Test
    public void defaultTitleNormalVsForcedSmart() {
        assertEquals("Alarm", AlarmDetails.resolveDefaultTitle(false, NORMAL_DEFAULT, SMART_DEFAULT, 0));
        assertEquals("Smart wakeup", AlarmDetails.resolveDefaultTitle(true, NORMAL_DEFAULT, SMART_DEFAULT, 0));
    }

    @Test
    public void defaultTitleClampsToTitleLimit() {
        assertEquals("Ala", AlarmDetails.resolveDefaultTitle(false, NORMAL_DEFAULT, SMART_DEFAULT, 3));
        assertEquals("Sma", AlarmDetails.resolveDefaultTitle(true, NORMAL_DEFAULT, SMART_DEFAULT, 3));
    }

    @Test
    public void titleForSaveBlankFallsBackToDefault() {
        assertEquals("Alarm", AlarmDetails.resolveTitleForSave(
            "   ", true, false, NORMAL_DEFAULT, SMART_DEFAULT, 0));
        assertEquals("Smart wakeup", AlarmDetails.resolveTitleForSave(
            "", true, true, NORMAL_DEFAULT, SMART_DEFAULT, 0));
        assertEquals("Alarm", AlarmDetails.resolveTitleForSave(
            null, true, false, NORMAL_DEFAULT, SMART_DEFAULT, 0));
    }

    @Test
    public void titleForSavePreservesAndTrimsCustomInput() {
        assertEquals("Morning run", AlarmDetails.resolveTitleForSave(
            "  Morning run  ", true, false, NORMAL_DEFAULT, SMART_DEFAULT, 0));
        assertEquals("Mor", AlarmDetails.resolveTitleForSave(
            "  Morning run  ", true, false, NORMAL_DEFAULT, SMART_DEFAULT, 3));
    }

    @Test
    public void titleForSavePassesThroughWhenTitleIsHidden() {
        assertEquals("raw", AlarmDetails.resolveTitleForSave(
            "raw", false, false, NORMAL_DEFAULT, SMART_DEFAULT, 0));
        assertEquals("", AlarmDetails.resolveTitleForSave(
            null, false, false, NORMAL_DEFAULT, SMART_DEFAULT, 0));
        assertEquals("  untouched  ", AlarmDetails.resolveTitleForSave(
            "  untouched  ", false, true, NORMAL_DEFAULT, SMART_DEFAULT, 3));
    }

    // ---------------------------------------------------------------------------------------
    // DateTimeUtils.getNarrowDayOfWeekLabel
    // ---------------------------------------------------------------------------------------

    @Test
    public void narrowChineseWeekdayLabelsNeverCollapseToStar() {
        final Locale[] chineseLocales = {
            Locale.SIMPLIFIED_CHINESE,
            Locale.forLanguageTag("zh-Hans-CN"),
            Locale.TRADITIONAL_CHINESE,
            Locale.forLanguageTag("zh-Hant-TW"),
        };
        final String[] expected = {"一", "二", "三", "四", "五", "六", "日"};
        for (final Locale locale : chineseLocales) {
            for (int i = 0; i < 7; i++) {
                final String label = DateTimeUtils.getNarrowDayOfWeekLabel(DayOfWeek.of(i + 1), locale);
                assertEquals("locale " + locale + " day " + (i + 1), expected[i], label);
            }
        }
    }

    @Test
    public void narrowEnglishWeekdayLabelsAreSingleLetters() {
        final String[] expected = {"M", "T", "W", "T", "F", "S", "S"};
        for (int i = 0; i < 7; i++) {
            assertEquals(expected[i], DateTimeUtils.getNarrowDayOfWeekLabel(DayOfWeek.of(i + 1), Locale.US));
        }
    }
}
