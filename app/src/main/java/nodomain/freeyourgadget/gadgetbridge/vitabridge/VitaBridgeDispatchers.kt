/*  Copyright (C) 2026 VitaBridge contributors

    This file is part of VitaBridge / Gadgetbridge.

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
package nodomain.freeyourgadget.gadgetbridge.vitabridge

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * Centralized coroutine dispatchers for VitaBridge background work, bounding concurrency for
 * serialized DB writes and memory-heavy image decoding.
 */
object VitaBridgeDispatchers {
    val io: CoroutineDispatcher = Dispatchers.IO
    val dbWriter: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)
    val imageDecode: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(2)
}
