/*  Copyright (C) 2015-2026 akasaka / Genjitsu Labs, Alicia Hormann, Andreas
    Böhler, Andreas Shimokawa, Arjan Schrijver, Carsten Pfeiffer, Damien Gaignon,
    Daniel Dakhno, Daniele Gobbetti, Dmitry Markin, JohnnySun, José Rebelo,
    Matthieu Baerts, Nephiel, Petr Vaněk, Uwe Hermann, Johannes Krude, Thomas Kuehne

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
package nodomain.freeyourgadget.gadgetbridge.devices;

/**
 * Describes how a device delivers heart rate readings when live data is requested.
 * This is a generic abstraction independent of any specific device brand or protocol.
 */
public enum RealtimeHeartRateMode {
    /** The device does not support heart rate measurements. */
    UNSUPPORTED,

    /** The device continuously streams heart rate readings via realtime data. */
    CONTINUOUS_STREAM,

    /** The device only provides a single heart rate reading per explicit request. */
    ONE_SHOT,

    /** The device manages heart rate delivery itself and needs a coordinator-specific implementation. */
    DEVICE_MANAGED
}
