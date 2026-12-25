package com.forest.android.assistant.core.task

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TaskManagerImageCopyTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun copiesImageIntoOtherTaskWithoutChangingSource() {
        val source = temporary.newFolder("来源任务")
        val target = temporary.newFolder("目标任务")
        val bytes = byteArrayOf(1, 2, 3, 4, -1)
        File(source, "button.png").writeBytes(bytes)

        val result = TaskManager.copyImage(File(source, "button.png"), target)

        assertFalse(result.reused)
        assertEquals("button.png", result.file.name)
        assertArrayEquals(bytes, result.file.readBytes())
        assertArrayEquals(bytes, File(source, "button.png").readBytes())
    }

    @Test fun reusesSameNameWithSameContent() {
        val source = temporary.newFolder("来源任务")
        val target = temporary.newFolder("目标任务")
        File(source, "button.png").writeText("same image")
        val existing = File(target, "button.png").apply { writeText("same image") }

        val result = TaskManager.copyImage(File(source, "button.png"), target)

        assertTrue(result.reused)
        assertEquals(existing.canonicalPath, result.file.canonicalPath)
        assertEquals(listOf("button.png"), target.listFiles()!!.map { it.name })
    }

    @Test fun renamesSameNameWithDifferentContentAndKeepsExistingImage() {
        val source = temporary.newFolder("来源任务")
        val target = temporary.newFolder("目标任务")
        File(source, "button.png").writeText("new image")
        File(target, "button.png").writeText("old image")
        File(target, "button_1.png").writeText("another image")

        val result = TaskManager.copyImage(File(source, "button.png"), target)

        assertFalse(result.reused)
        assertEquals("button_2.png", result.file.name)
        assertEquals("new image", result.file.readText())
        assertEquals("old image", File(target, "button.png").readText())
        assertEquals("another image", File(target, "button_1.png").readText())
    }

    @Test fun createsTargetDirectoryAndRejectsMissingSource() {
        val source = temporary.newFolder("来源任务")
        File(source, "button.png").writeText("image")
        val target = File(temporary.root, "目标任务/images")

        val result = TaskManager.copyImage(File(source, "button.png"), target)

        assertTrue(target.isDirectory)
        assertEquals("button.png", result.file.name)
        assertThrows(IllegalArgumentException::class.java) {
            TaskManager.copyImage(File(source, "missing.png"), target)
        }
    }

    @Test fun uniqueImageNameSanitizesNamesAndAddsSuffix() {
        val directory = temporary.newFolder("images")
        assertEquals("按钮.png", TaskManager.uniqueImageName(directory, "folder/按钮.png"))
        assertEquals("无扩展名.png", TaskManager.uniqueImageName(directory, "无扩展名"))
        File(directory, "按钮.png").writeText("one")
        assertEquals("按钮_1.png", TaskManager.uniqueImageName(directory, "按钮.png"))
        assertEquals("a_b.png", TaskManager.uniqueImageName(directory, "a*b.png"))
    }
}
