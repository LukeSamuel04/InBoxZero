package com.example.inboxzero.core.export

import org.junit.Assert.assertEquals
import org.junit.Test

class ExperimentDataExporterTest {

    @Test
    fun escapeCsvCell_leavesPlainTextAndChineseUntouched() {
        assertEquals("", ExperimentDataExporter.escapeCsvCell(""))
        assertEquals("com.tencent.mm", ExperimentDataExporter.escapeCsvCell("com.tencent.mm"))
        assertEquals("塔科夫开黑车队群", ExperimentDataExporter.escapeCsvCell("塔科夫开黑车队群"))
    }

    @Test
    fun escapeCsvCell_quotesCommasQuotesNewlinesAndEdgeSpaces() {
        assertEquals("\"你好, 世界\"", ExperimentDataExporter.escapeCsvCell("你好, 世界"))
        assertEquals("\"他说：\"\"收到\"\"\"", ExperimentDataExporter.escapeCsvCell("他说：\"收到\""))
        assertEquals(
            "\"第一轮邮件\n第二轮回复\"",
            ExperimentDataExporter.escapeCsvCell("第一轮邮件\n第二轮回复")
        )
        assertEquals("\" leadingSpace\"", ExperimentDataExporter.escapeCsvCell(" leadingSpace"))
    }
}
