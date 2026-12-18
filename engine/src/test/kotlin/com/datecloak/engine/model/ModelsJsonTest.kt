package com.datecloak.engine.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelsJsonTest {
    private val target = TargetMoment.fromLocal(java.time.LocalDateTime.parse("2026-12-17T20:34:59"), "Asia/Kolkata")

    @Test
    fun filePlanRoundTripsThroughEventJson() {
        val plan = FilePlan(
            path = "/storage/emulated/0/DCIM/photo.jpg",
            size = 123_456,
            md5Prefix = "0123456789abcdef",
            kind = FileKind.IMAGE,
            engineId = "JpegEngine",
            supported = true,
            archivePolicy = false,
            fields = listOf(
                FieldPlan("exif.DateTimeOriginal", "Capture date (EXIF)", "2001:02:03 04:05:06", "2026:12:17 20:34:59"),
                FieldPlan("fs.mtime", "Filesystem modified time", null, "2026-12-17T20:34:59+05:30"),
            ),
            warnings = listOf(PlanWarning("W1", "example warning", blocking = false)),
        )
        val encoded = EventJson.encode(plan)
        val decoded = EventJson.decode<FilePlan>(encoded)
        assertEquals(plan, decoded)
        assertTrue(encoded.contains("\"engineId\":\"JpegEngine\""))
        assertTrue(encoded.contains("\"archivePolicy\":false"))
    }

    @Test
    fun applyOutcomesRoundTripWithDiscriminator() {
        val success: ApplyOutcome = ApplyOutcome.Success(7)
        val failure: ApplyOutcome = ApplyOutcome.Failed("verify failed")
        val event1 = JobEvent("result", "job-1", index = 0, outcome = success, verify = VerifyReport(ok = true))
        val event2 = JobEvent("result", "job-1", index = 1, outcome = failure)

        val d1 = EventJson.decode<JobEvent>(EventJson.encode(event1))
        val d2 = EventJson.decode<JobEvent>(EventJson.encode(event2))
        assertEquals(event1, d1)
        assertEquals(event2, d2)
        assertTrue(EventJson.encode(event1).contains("\"type\":\"success\""))
        assertTrue(EventJson.encode(event2).contains("\"type\":\"failed\""))
    }

    @Test
    fun jobRoundTrips() {
        val job = Job(
            id = "job-abc",
            target = target,
            options = ApplyOptions(keepInode = false, keepBackup = true),
            state = JobState.PREVIEWED,
            files = listOf(
                FileJob(
                    path = "/storage/emulated/0/a.png",
                    name = "a.png",
                    kind = FileKind.IMAGE,
                    engineId = "PngEngine",
                    status = FileStatus.READY,
                ),
            ),
            createdAtEpochMillis = 1_800_000_000_000L,
        )
        assertEquals(job, EventJson.decode<Job>(EventJson.encode(job)))
    }

    @Test
    fun scanNodeTreeRoundTrips() {
        val tree = ScanNode(
            path = "/storage/emulated/0/DCIM",
            name = "DCIM",
            isDir = true,
            children = listOf(
                ScanNode("/storage/emulated/0/DCIM/a.jpg", "a.jpg", 42, isDir = false, kind = FileKind.IMAGE),
            ),
        )
        assertEquals(tree, EventJson.decode<ScanNode>(EventJson.encode(tree)))
    }

    @Test
    fun batchOf500FieldsStaysUnder100Kilobytes() {
        val fields = (0 until 500).map { i ->
            FieldPlan(
                key = "exif.Field$i",
                label = "Field $i",
                oldValue = "2001:02:03 04:05:06",
                newValue = "2026:12:17 20:34:59",
            )
        }
        val plan = FilePlan(
            path = "/storage/emulated/0/DCIM/photo.jpg",
            size = 4_000_000,
            md5Prefix = "0123456789abcdef",
            kind = FileKind.IMAGE,
            engineId = "JpegEngine",
            supported = true,
            archivePolicy = false,
            fields = fields,
        )
        val encoded = EventJson.encode(plan)
        val bytes = encoded.toByteArray(Charsets.UTF_8).size
        assertTrue("encoded plan was $bytes bytes", bytes < 100_000)
        assertEquals(500, EventJson.decode<FilePlan>(encoded).fields.size)
    }

    @Test
    fun unknownJsonFieldsAreIgnored() {
        val json = Json { ignoreUnknownKeys = true }
        val decoded = json.decodeFromString(
            FilePlan.serializer(),
            """{"path":"/x","size":1,"kind":"IMAGE","engineId":"E","supported":true,"archivePolicy":false,"extra":"ignored"}""",
        )
        assertEquals("/x", decoded.path)
    }
}
