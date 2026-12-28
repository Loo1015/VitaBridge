package nodomain.freeyourgadget.gadgetbridge.activities

import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.entities.Alarm
import nodomain.freeyourgadget.gadgetbridge.entities.AlarmDao
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import org.slf4j.LoggerFactory

/** A position can be regular, smart-only, or independently switchable. Never move
 * a switchable alarm just because another position is free. */
class AlarmSlots(private val device: GBDevice, current: Alarm, slots: List<Alarm>) {
    private val coordinator = device.deviceCoordinator
    private val dynamic = coordinator.supportsDynamicAlarmSlots(device)
    private fun forced(slot: Alarm) = coordinator.forcedSmartWakeup(device, slot.position)
    private val dedicated = slots.filter { forced(it) }
    val hasDedicated = dedicated.isNotEmpty()
    val hasRegular = dynamic || slots.size > dedicated.size
    val currentForced = forced(current)
    val regular = if (!currentForced) {
        current
    } else {
        slots.filter { it.unused && !forced(it) }.minByOrNull { it.position }
            ?: if (dynamic) nextFreeRegularSlot(device, slots, current.deviceId, current.userId) else null
    }
    val smart = if (currentForced || coordinator.supportsSmartWakeup(device, current.position)) {
        current
    } else {
        dedicated.firstOrNull { it.unused }
    }

    companion object {
        private const val MAX_DYNAMIC_POSITION = 254

        private fun nextFreeRegularSlot(
            device: GBDevice,
            slots: List<Alarm>,
            fallbackDeviceId: Long = -1L,
            fallbackUserId: Long = -1L,
        ): Alarm? {
            val coordinator = device.deviceCoordinator
            val existingPositions = slots.map { it.position }.toSet()
            val pos = (0..MAX_DYNAMIC_POSITION).firstOrNull {
                it !in existingPositions && !coordinator.forcedSmartWakeup(device, it)
            } ?: return null

            var deviceId = if (fallbackDeviceId > 0L) fallbackDeviceId else -1L
            var userId = if (fallbackUserId > 0L) fallbackUserId else -1L
            if (deviceId <= 0L || userId <= 0L) {
                val seeded = slots.firstOrNull { it.deviceId > 0L && it.userId > 0L }
                if (seeded != null) {
                    deviceId = seeded.deviceId
                    userId = seeded.userId
                } else {
                    try {
                        GBApplication.acquireDB().use { db ->
                            val session = db.daoSession
                            deviceId = DBHelper.getDevice(device, session).id!!
                            userId = DBHelper.getUser(session).id!!
                        }
                    } catch (e: Exception) {
                        LoggerFactory.getLogger(AlarmSlots::class.java)
                            .error("Unable to resolve device/user ids for dynamic alarm slot", e)
                        return null
                    }
                }
            }
            return Alarm(
                deviceId, userId, pos, false, false, null, false,
                Alarm.ALARM_ONCE.toInt(), 6, 30, true, "", "", 0, true,
            )
        }

        @JvmStatic
        fun firstFree(device: GBDevice, slots: List<Alarm>): Alarm? {
            val free = slots.filter { it.unused }.sortedBy { it.position }
            free.firstOrNull { !device.deviceCoordinator.forcedSmartWakeup(device, it.position) }?.let { return it }
            if (device.deviceCoordinator.supportsDynamicAlarmSlots(device)) {
                nextFreeRegularSlot(device, slots)?.let { return it }
            }
            return free.firstOrNull()
        }

        /** Recheck the destination after any device refresh, in the same transaction
         * that releases the source and writes the new alarm. */
        internal fun move(source: Alarm, target: Alarm): Boolean = try {
            GBApplication.acquireDB().use { db ->
                val session = db.daoSession
                val dao = session.alarmDao
                session.callInTx {
                    fun stored(position: Int) = dao.queryBuilder().where(
                        AlarmDao.Properties.DeviceId.eq(source.deviceId),
                        AlarmDao.Properties.UserId.eq(source.userId),
                        AlarmDao.Properties.Position.eq(position),
                    ).unique()
                    if (stored(target.position)?.unused == false) return@callInTx false
                    if (!source.unused) {
                        val old = stored(source.position) ?: return@callInTx false
                        if (old.unused || old.hour != source.hour || old.minute != source.minute ||
                            old.repetition != source.repetition || old.enabled != source.enabled
                        ) return@callInTx false
                        old.enabled = false
                        old.unused = true
                        dao.insertOrReplace(old)
                    }
                    dao.insertOrReplace(target)
                    true
                }
            }
        } catch (e: Exception) {
            LoggerFactory.getLogger(AlarmSlots::class.java).error("Unable to change alarm position", e)
            false
        }
    }
}
