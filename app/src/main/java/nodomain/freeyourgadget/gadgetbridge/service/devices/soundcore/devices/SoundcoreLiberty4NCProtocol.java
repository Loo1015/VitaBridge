package nodomain.freeyourgadget.gadgetbridge.service.devices.soundcore.devices;

import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;

public class SoundcoreLiberty4NCProtocol extends SoundcoreLibertyProtocol {
    private static final int DEVICE_INFO_CASE_BATTERY_OFFSET = 139;

    public SoundcoreLiberty4NCProtocol(final GBDevice device) {
        super(device);
    }

    @Override
    protected int getDeviceInfoCaseBatteryOffset() {
        return DEVICE_INFO_CASE_BATTERY_OFFSET;
    }

    /**
     * On A3947, CMD_NOTIFY_BATTERY_INFO (0x0301) carries [left, right, new_left, new_right],
     * not case battery. Case battery is reported in CMD_GET_DEVICE_INFO (0x0101) at offset 139.
     */
    @Override
    protected int[] getBatteryIndexes(final int payloadLength) {
        return new int[]{battery_earphone_left, battery_earphone_right};
    }

    /**
     * Environment detection, transportation mode
     */
    @Override
    protected byte[] getAdvancedAudioModeTrailer() {
        return new byte[]{0x01, 0x00};
    }
}
