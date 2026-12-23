package com.f1dash.eq

import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

class F1UdpParser(
    private val port: Int,
    private val onTelemetryReady: (String) -> Unit
) : Thread() {

    @Volatile
    private var running = true
    private var socket: DatagramSocket? = null

    private val state = JSONObject()
    private var bestLapMs: Long = Long.MAX_VALUE
    private var lastFrameSent: Long = 0

    private val maxTrackMeters = 8000
    private val currentLapTrace = LongArray(maxTrackMeters) { -1L }
    private val bestLapTrace = LongArray(maxTrackMeters) { -1L }
    private var hasBestTrace = false
    private var lastLapNumber = -1
    private var lastTrackId = -1
private var pktCount: Long = 0

    private var pbS1Ms: Long = Long.MAX_VALUE
    private var pbS2Ms: Long = Long.MAX_VALUE
    private var pbS3Ms: Long = Long.MAX_VALUE
    private var sessionBestS1Ms: Long = Long.MAX_VALUE
    private var sessionBestS2Ms: Long = Long.MAX_VALUE
    private var sessionBestS3Ms: Long = Long.MAX_VALUE

    override fun run() {
        try {
            socket = DatagramSocket(null).apply {
                reuseAddress = true
                 broadcast = true
                bind(InetSocketAddress("0.0.0.0", port))
            }
            onTelemetryReady("{\"udpStatus\":\"IN ASCOLTO\"}")

            val buffer = ByteArray(2048)

            while (running) {
                val packet = DatagramPacket(buffer, buffer.size)
                socket?.receive(packet)

                if (packet.length < 29) continue
                val bb = ByteBuffer.wrap(packet.data, 0, packet.length).order(ByteOrder.LITTLE_ENDIAN)

                val packetFormat = bb.short.toInt() and 0xFFFF
                pktCount++


                if (packetFormat < 2023) continue
                bb.get()
                bb.get()
                bb.get()
                bb.get()
                val packetId = bb.get().toInt() and 0xFF
                bb.long
                bb.float
                bb.int
                bb.int
                val playerIdx = bb.get().toInt() and 0xFF
                bb.get()

                if (playerIdx >= 22) continue
                state.put("connected", true)

                when (packetId) {
                    1 -> parseSessionPacket(bb)
                    2 -> parseLapDataPacket(bb, playerIdx)
                    5 -> parseCarSetupPacket(bb, playerIdx)
                    6 -> parseCarTelemetryPacket(bb, playerIdx)
                    7 -> parseCarStatusPacket(bb, playerIdx)
                    10 -> parseCarDamagePacket(bb, playerIdx)
                }

                val now = System.currentTimeMillis()
                if (now - lastFrameSent >= 33 && state.length() > 0) {
                    lastFrameSent = now
                    state.put("pktCount", pktCount)
state.put("lastPktId", packetId)

                    onTelemetryReady(state.toString())
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
            onTelemetryReady("{\"udpStatus\":\"ERRORE: ${e.message}\"}")

        }
    }

    private fun resetSessionRecords() {
        bestLapMs = Long.MAX_VALUE
        hasBestTrace = false
        lastLapNumber = -1
        currentLapTrace.fill(-1L)
        bestLapTrace.fill(-1L)
        pbS1Ms = Long.MAX_VALUE
        pbS2Ms = Long.MAX_VALUE
        pbS3Ms = Long.MAX_VALUE
        sessionBestS1Ms = Long.MAX_VALUE
        sessionBestS2Ms = Long.MAX_VALUE
        sessionBestS3Ms = Long.MAX_VALUE
        state.put("delta", 0.0)
    }

    private fun parseSessionPacket(bb: ByteBuffer) {
        if (bb.limit() < 650) return
        bb.get()
        bb.get()
        bb.get()
        val totalLaps = bb.get().toInt() and 0xFF
        bb.short
        bb.get()
        val trackId = bb.get().toInt()

        if (trackId != lastTrackId) {
            lastTrackId = trackId
            resetSessionRecords()
        }

        bb.get()
        bb.short
        bb.short
        bb.get()
        bb.get()
        bb.get()
        bb.get()
        bb.get()
        bb.get()

        bb.position(bb.position() + 105)

        val safetyCarStatus = bb.get().toInt() and 0xFF
        bb.get()
        bb.get()
        bb.position(bb.position() + 512)

        bb.get()
        bb.get()
        bb.int
        bb.int
        bb.int

        val pitIdealLap = bb.get().toInt() and 0xFF
        val pitLatestLap = bb.get().toInt() and 0xFF

        state.put("totalLaps", totalLaps)
        state.put("sc", safetyCarStatus)

        val pitWin = state.optJSONObject("pitWin") ?: JSONObject()
        pitWin.put("ideal", pitIdealLap)
        pitWin.put("latest", pitLatestLap)
        state.put("pitWin", pitWin)
    }
    private fun parseLapDataPacket(bb: ByteBuffer, playerIdx: Int) {
        val structSize = 57

        for (i in 0 until 22) {
            val offset = 29 + (i * structSize)
            if (bb.limit() >= offset + 14) {
                val otherLastLap = bb.getInt(offset).toLong() and 0xFFFFFFFFL
                val oS1Ms = (bb.getShort(offset + 8).toInt() and 0xFFFF) + ((bb.get(offset + 10).toInt() and 0xFF) * 60000L)
                val oS2Ms = (bb.getShort(offset + 11).toInt() and 0xFFFF) + ((bb.get(offset + 13).toInt() and 0xFF) * 60000L)
                if (oS1Ms in 1 until sessionBestS1Ms) sessionBestS1Ms = oS1Ms
                if (oS2Ms in 1 until sessionBestS2Ms) sessionBestS2Ms = oS2Ms
                if (otherLastLap > 0 && oS1Ms > 0 && oS2Ms > 0) {
                    val oS3Ms = otherLastLap - oS1Ms - oS2Ms
                    if (oS3Ms in 1 until sessionBestS3Ms) sessionBestS3Ms = oS3Ms
                }
            }
        }

        val baseOffset = 29 + (playerIdx * structSize)
        if (bb.limit() < baseOffset + structSize) return

        bb.position(baseOffset)
        val lastLapMs = bb.int.toLong() and 0xFFFFFFFFL
        val currLapMs = bb.int.toLong() and 0xFFFFFFFFL
        val s1MsPart = bb.short.toInt() and 0xFFFF
        val s1MinPart = bb.get().toInt() and 0xFF
        val s2MsPart = bb.short.toInt() and 0xFFFF
        val s2MinPart = bb.get().toInt() and 0xFF
        val deltaCarInFrontMs = bb.short.toInt() and 0xFFFF
        val deltaCarInFrontMin = bb.get().toInt() and 0xFF
        bb.short
        bb.get()
        val lapDistance = bb.float
        bb.float
        val safetyCarDelta = bb.float
        val carPos = bb.get().toInt() and 0xFF
        val currentLapNum = bb.get().toInt() and 0xFF
        val pitStatus = bb.get().toInt() and 0xFF
        val numPitStops = bb.get().toInt() and 0xFF
        bb.get()
        val currentLapInvalid = bb.get().toInt() and 0xFF

        if (lastLapNumber != -1 && currentLapNum != lastLapNumber) {
            if (currentLapNum < lastLapNumber) {
                currentLapTrace.fill(-1L)
            } else {
                if (lastLapMs in 1 until bestLapMs) {
                    bestLapMs = lastLapMs
                    state.put("bestLap", formatLapTime(bestLapMs))
                    System.arraycopy(currentLapTrace, 0, bestLapTrace, 0, maxTrackMeters)
                    hasBestTrace = true
                }
                currentLapTrace.fill(-1L)
            }
        } else if (lastLapMs in 1 until bestLapMs) {
            bestLapMs = lastLapMs
            state.put("bestLap", formatLapTime(bestLapMs))
        }
        lastLapNumber = currentLapNum

        if (!lapDistance.isNaN() && !lapDistance.isInfinite()) {
            val meterIdx = lapDistance.toInt()
            if (meterIdx in 0 until maxTrackMeters && currLapMs > 0) {
                if (currentLapInvalid == 0) {
                    currentLapTrace[meterIdx] = currLapMs
                }
                if (hasBestTrace) {
                    val refTime = findReferenceTime(meterIdx)
                    if (refTime > 0) {
                        val deltaSec = (currLapMs - refTime) / 1000.0
                        state.put("delta", deltaSec)
                    }
                }
            }
        }

        val s1TotalMs = (s1MinPart * 60000L) + s1MsPart
        val s2TotalMs = (s2MinPart * 60000L) + s2MsPart
        val s3TotalMs = if (lastLapMs > 0 && s1TotalMs > 0 && s2TotalMs > 0) (lastLapMs - s1TotalMs - s2TotalMs) else 0L

        if (s1TotalMs in 1..pbS1Ms) pbS1Ms = s1TotalMs
        if (s2TotalMs in 1..pbS2Ms) pbS2Ms = s2TotalMs
        if (s3TotalMs in 1..pbS3Ms) pbS3Ms = s3TotalMs

        val s1Color = getSectorColor(s1TotalMs, pbS1Ms, sessionBestS1Ms)
        val s2Color = getSectorColor(s2TotalMs, pbS2Ms, sessionBestS2Ms)
        val s3Color = getSectorColor(s3TotalMs, pbS3Ms, sessionBestS3Ms)

        if (lastLapMs > 0) state.put("lastLap", formatLapTime(lastLapMs))
        if (currLapMs > 0) state.put("currLap", formatLapTime(currLapMs))

        state.put("pos", carPos)
        state.put("lap", currentLapNum)
        state.put("pit", if (pitStatus > 0) 1 else 0)
        state.put("scDelta", if (safetyCarDelta.isNaN() || safetyCarDelta.isInfinite()) 0.0 else safetyCarDelta.toDouble())

        val gapAheadSec = ((deltaCarInFrontMin * 60000L) + deltaCarInFrontMs) / 1000.0
        state.put("gapAhead", gapAheadSec)

        var gapBehindSec = 0.0
        for (i in 0 until 22) {
            val offset = 29 + (i * structSize)
            if (bb.limit() >= offset + 35) {
                val pos = bb.get(offset + 32).toInt() and 0xFF
                if (pos == carPos + 1) {
                    val behindMs = bb.getShort(offset + 14).toInt() and 0xFFFF
                    val behindMin = bb.get(offset + 16).toInt() and 0xFF
                    gapBehindSec = ((behindMin * 60000L) + behindMs) / 1000.0
                    break
                }
            }
        }
        state.put("gapBehind", gapBehindSec)

        val sectors = JSONObject().apply {
            put("s1", if (s1TotalMs > 0) formatSectorTime(s1TotalMs) else "--.---")
            put("s1Color", s1Color)
            put("s2", if (s2TotalMs > 0) formatSectorTime(s2TotalMs) else "--.---")
            put("s2Color", s2Color)
            put("s3", if (s3TotalMs > 0) formatSectorTime(s3TotalMs) else "--.---")
            put("s3Color", s3Color)
        }
        state.put("sectors", sectors)

        val pitWin = state.optJSONObject("pitWin") ?: JSONObject()
        pitWin.put("stops", numPitStops)
        state.put("pitWin", pitWin)
    }
    private fun findReferenceTime(meterIdx: Int): Long {
        if (bestLapTrace[meterIdx] > 0) return bestLapTrace[meterIdx]
        for (offset in 1..15) {
            if (meterIdx - offset >= 0 && bestLapTrace[meterIdx - offset] > 0) {
                return bestLapTrace[meterIdx - offset]
            }
            if (meterIdx + offset < maxTrackMeters && bestLapTrace[meterIdx + offset] > 0) {
                return bestLapTrace[meterIdx + offset]
            }
        }
        return -1L
    }

    private fun getSectorColor(currMs: Long, pbMs: Long, sessionBestMs: Long): Int {
        if (currMs <= 0) return 0
        if (currMs <= sessionBestMs) return 3
        if (currMs <= pbMs) return 2
        return 1
    }

    private fun parseCarSetupPacket(bb: ByteBuffer, playerIdx: Int) {
        val structSize = 50
        val baseOffset = 29 + (playerIdx * structSize)
        if (bb.limit() < baseOffset + 10) return
        val diffOnThrottle = bb.get(baseOffset + 2).toInt() and 0xFF
        state.put("diff", diffOnThrottle)
    }

    private fun parseCarTelemetryPacket(bb: ByteBuffer, playerIdx: Int) {
        val structSize = 60
        val baseOffset = 29 + (playerIdx * structSize)
        if (bb.limit() < baseOffset + structSize) return

        bb.position(baseOffset)
        val speed = bb.short.toInt() and 0xFFFF
        bb.float
        bb.float
        bb.float
        bb.get()
        val gear = bb.get().toInt()
        val rpm = bb.short.toInt() and 0xFFFF
        val drs = bb.get().toInt() and 0xFF
        bb.get()
        bb.short

        bb.position(bb.position() + 8)
        val rlSurf = bb.get().toInt() and 0xFF
        val rrSurf = bb.get().toInt() and 0xFF
        val flSurf = bb.get().toInt() and 0xFF
        val frSurf = bb.get().toInt() and 0xFF
        val rlInner = bb.get().toInt() and 0xFF
        val rrInner = bb.get().toInt() and 0xFF
        val flInner = bb.get().toInt() and 0xFF
        val frInner = bb.get().toInt() and 0xFF

        val suggGearOffset = 29 + (22 * structSize) + 2
        val suggGear = if (bb.limit() > suggGearOffset) bb.get(suggGearOffset).toInt() else 0

        state.put("speed", speed)
        state.put("gear", gear)
        state.put("suggGear", suggGear)
        state.put("rpm", rpm)
        state.put("drs", if (drs == 1) 2 else (state.optInt("drsAllowed", 0)))

        val tyres = state.optJSONObject("tyres") ?: JSONObject()
        tyres.put("flTemp", (flSurf + flInner) / 2)
        tyres.put("frTemp", (frSurf + frInner) / 2)
        tyres.put("rlTemp", (rlSurf + rlInner) / 2)
        tyres.put("rrTemp", (rrSurf + rrInner) / 2)
        state.put("tyres", tyres)
    }

    private fun parseCarStatusPacket(bb: ByteBuffer, playerIdx: Int) {
        val structSize = 55
        val baseOffset = 29 + (playerIdx * structSize)
        if (bb.limit() < baseOffset + structSize) return

        bb.position(baseOffset)
        bb.get()
        bb.get()
        bb.get()
        val frontBrakeBias = bb.get().toInt() and 0xFF
        bb.get()
        bb.float
        bb.float
        bb.float
        bb.short
        bb.short
        bb.get()
        val drsAllowed = bb.get().toInt() and 0xFF
        bb.short
        bb.get()
        val visualTyreCompound = bb.get().toInt() and 0xFF
        val tyresAgeLaps = bb.get().toInt() and 0xFF
        val vehicleFiaFlags = bb.get().toInt()
        bb.float
        bb.float
        val ersStoreEnergy = bb.float
        val ersDeployMode = bb.get().toInt() and 0xFF
        val ersHarvestedMGUK = bb.float
        val ersHarvestedMGUH = bb.float
        val ersDeployedThisLap = bb.float

        val ersPct = ((ersStoreEnergy / 4000000.0) * 100.0).coerceIn(0.0, 100.0)
        val deployPct = ((ersDeployedThisLap / 4000000.0) * 100.0).coerceIn(0.0, 100.0)
        val harvestPct = (((ersHarvestedMGUK + ersHarvestedMGUH) / 4000000.0) * 100.0).coerceIn(0.0, 100.0)

        state.put("bbal", frontBrakeBias.toDouble())
        state.put("drsAllowed", if (drsAllowed == 1) 1 else 0)
        state.put("tyreComp", visualTyreCompound)
        state.put("tyreAge", tyresAgeLaps)
        state.put("flag", if (vehicleFiaFlags > 0) vehicleFiaFlags else 0)
        state.put("ersPct", ersPct)
        state.put("ersMode", ersDeployMode)
        state.put("deployPct", deployPct)
        state.put("harvestPct", harvestPct)
    }

    private fun parseCarDamagePacket(bb: ByteBuffer, playerIdx: Int) {
        val structSize = 46
        val baseOffset = 29 + (playerIdx * structSize)
        if (bb.limit() < baseOffset + 16) return

        bb.position(baseOffset)
        val rlWear = bb.float
        val rrWear = bb.float
        val flWear = bb.float
        val frWear = bb.float

        val tyres = state.optJSONObject("tyres") ?: JSONObject()
        tyres.put("flWear", if (flWear.isNaN()) 0.0 else flWear.toDouble())
        tyres.put("frWear", if (frWear.isNaN()) 0.0 else frWear.toDouble())
        tyres.put("rlWear", if (rlWear.isNaN()) 0.0 else rlWear.toDouble())
        tyres.put("rrWear", if (rrWear.isNaN()) 0.0 else rrWear.toDouble())
        state.put("tyres", tyres)
    }

    private fun formatLapTime(ms: Long): String {
        val minutes = ms / 60000
        val seconds = (ms % 60000) / 1000
        val millis = ms % 1000
        return String.format(Locale.US, "%02d:%02d.%03d", minutes, seconds, millis)
    }

    private fun formatSectorTime(ms: Long): String {
        val seconds = ms / 1000
        val millis = ms % 1000
        return String.format(Locale.US, "%d.%03d", seconds, millis)
    }

    fun stopParser() {
        running = false
        socket?.close()
    }
}
