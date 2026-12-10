package com.example.qrcode.test;

import com.example.qrcode.utils.FFmpegUtil;
import org.junit.Test;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.File;
import static org.junit.Assert.*;

/**
 * 文件预检功能单元测试
 * 测试 FFmpegUtil.validateVideoFile() 方法
 */
public class FileValidationTest {

    /** 测试不存在的文件 */
    @Test
    public void testNonExistentFile() throws Exception {
        File tempFile = new File("/tmp/this_does_not_exist_12345.mp4");
        FFmpegUtil.ValidationResult result = FFmpegUtil.validateVideoFile(tempFile.getAbsolutePath());
        assertFalse("文件不存在应该验证失败", result.success);
        assertTrue("消息应包含'文件不存在'", result.message.contains("文件不存在"));
    }

    /** 测试空文件 */
    @Test
    public void testEmptyFile() throws Exception {
        File emptyFile = new File("/tmp/test_empty_video_12345.txt");
        if (!emptyFile.createNewFile()) {
            System.out.println("跳过：无法创建测试文件");
            return;
        }
        try {
            FFmpegUtil.ValidationResult result = FFmpegUtil.validateVideoFile(emptyFile.getAbsolutePath());
            assertFalse("空文件应该验证失败", result.success);
            assertTrue("消息应说明文件过小", result.message.contains("文件过小"));
        } finally {
            emptyFile.delete();
        }
    }

    /** 测试小文件（< 100KB） */
    @Test
    public void testSmallFile() throws Exception {
        File smallFile = new File("/tmp/test_small_video_12345.mp4");
        if (!smallFile.createNewFile()) {
            System.out.println("跳过：无法创建测试文件");
            return;
        }
        try {
            // 写入 1KB 数据
            try (FileOutputStream fos = new FileOutputStream(smallFile)) {
                byte[] data = new byte[1024];
                fos.write(data);
            }
            FFmpegUtil.ValidationResult result = FFmpegUtil.validateVideoFile(smallFile.getAbsolutePath());
            assertFalse("小文件应该验证失败", result.success);
            assertTrue("消息应说明文件过小", result.message.contains("文件过小"));
        } finally {
            smallFile.delete();
        }
    }

    /** 测试不合法的"视频"文件（有正确大小但内容无效） */
    @Test
    public void testInvalidVideoFile() throws Exception {
        // 创建一个有视频扩展名且大小合理但内容无效的文件
        File invalidFile = new File("/tmp/test_invalid_video_12345.mp4");
        if (!invalidFile.createNewFile()) {
            System.out.println("跳过：无法创建测试文件");
            return;
        }
        try {
            // 写入 2MB 随机数据
            try (FileOutputStream fos = new FileOutputStream(invalidFile)) {
                byte[] data = new byte[2048 * 1024];
                for (int i = 0; i < data.length; i++) {
                    data[i] = (byte) (i % 256);
                }
                fos.write(data);
            }
            FFmpegUtil.ValidationResult result = FFmpegUtil.validateVideoFile(invalidFile.getAbsolutePath());
            assertFalse("无效视频应该验证失败", result.success);
            assertTrue("消息应包含'FFmpeg 探测失败'", result.message.contains("FFmpeg 探测失败"));
        } finally {
            invalidFile.delete();
        }
    }

    /** 测试文件大小格式化 */
    @Test
    public void testFormatFileSize() throws Exception {
        assertEquals("512B", FFmpegUtil.formatFileSize(512));
        assertEquals("1.0KB", FFmpegUtil.formatFileSize(1024));
        assertEquals("1.0MB", FFmpegUtil.formatFileSize(1024 * 1024));
        assertEquals("1.0GB", FFmpegUtil.formatFileSize(1024L * 1024 * 1024));
    }

    /** 测试空路径 */
    @Test
    public void testEmptyPath() throws Exception {
        FFmpegUtil.ValidationResult result = FFmpegUtil.validateVideoFile("");
        assertFalse("空路径应该验证失败", result.success);
        assertTrue("消息应说明问题", result.message.length() > 0);
    }

    /** 测试文件扩展名提取 */
    @Test
    public void testGetFileExtension() throws Exception {
        assertEquals("mp4", FFmpegUtil.getFileExtension("video.mp4"));
        assertEquals("avi", FFmpegUtil.getFileExtension("video.avi"));
        assertEquals("无扩展名", FFmpegUtil.getFileExtension("video"));
    }
}
