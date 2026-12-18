package nodomain.freeyourgadget.gadgetbridge.activities

import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.entities.Alarm
import nodomain.freeyourgadget.gadgetbridge.entities.AlarmDao
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import org.slf4j.LoggerFactory

/** A position can be regular, smart-only, or independently switchable. Never move
 * a switchable alarm just because another position is free. */
class AlarmSlots(private val device: GBDevice, current: Alarm, slots: List<Alarm>) {
    private val coordinator = device.deviceCoordinator
    private fun forced(slot: Alarm) = coordinator.forcedSmartWakeup(device, slot.position)
    private val dedicated = slots.filter { forced(it) }
    val hasDedicated = dedicated.isNotEmpty()
    val hasRegular = slots.size > dedicated.size
    val currentForced = forced(current)
    val regular = if (!currentForced) current else slots.firstOrNull { it.unused && !forced(it) }
    val smart = if (currentForced || coordinator.supportsSmartWakeup(device, current.position)) {
        current
    } else {
        dedicated.firstOrNull { it.unused }
    }

    companion object {
        @JvmStatic
        fun firstFree(device: GBDevice, slots: List<Alarm>): Alarm? {
            val free = slots.filter { it.unused }
            return free.firstOrNull { !device.deviceCoordinator.forcedSmartWakeup(device, it.position) }
                ?: free.firstOrNull()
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
