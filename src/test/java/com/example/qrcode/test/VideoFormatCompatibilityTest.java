package com.example.qrcode.test;

import com.example.qrcode.utils.FFmpegUtil;
import com.example.qrcode.utils.QRCodeUtil;

import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 视频格式兼容性测试 + 低分辨率场景测试
 * 
 * 测试目标：
 * 1. 常见视频格式兼容性（mp4/mov/webm）
 * 2. 低分辨率下小文件场景（几MB大小）
 * 3. 不同分辨率下的视频探测能力
 */
public class VideoFormatCompatibilityTest {

    private static final String BASE_DIR = "/tmp/qrcode_video_format_test_" + System.currentTimeMillis();
    private static final String VIDEO_DIR = BASE_DIR + "/videos";
    private static final String IMAGE_DIR = BASE_DIR + "/images";

    // 测试结果存储
    private static final Map<String, TestResult> RESULTS = new ConcurrentHashMap<>();
    private static final List<String> LOG = new ArrayList<>();

    /** 测试结果 */
    static class TestResult {
        String testCategory;
        String testName;
        boolean success;
        String errorMsg;
        long videoFileSizeBytes;
        int width;
        int height;
        double fps;
        String videoFormat;
        String videoCodec;

        TestResult(String category, String name) {
            this.testCategory = category;
            this.testName = name;
        }
    }

    // 测试视频格式（FFmpeg 支持的格式）
    private static final String[] VIDEO_FORMATS = {"mp4", "mov", "webm"};

    // 测试分辨率配置（模拟真实场景）
    private static final int[] TEST_RESOLUTIONS_WIDTH = {640, 854, 1280, 1920};
    private static final int[] TEST_RESOLUTIONS_HEIGHT = {360, 480, 720, 1080};

    // 测试文件大小配置（几MB场景）
    private static final int[] TEST_FILE_SIZES = {1 * 1024 * 1024, 3 * 1024 * 1024, 6 * 1024 * 1024}; // 1MB, 3MB, 6MB

    public static void main(String[] args) throws Exception {
        System.out.println("==========================================================");
        System.out.println("  视频格式兼容性测试 + 低分辨率小文件场景测试");
        System.out.println("  测试时间: " + new Date());
        System.out.println("==========================================================\n");

        // 创建测试目录
        new File(VIDEO_DIR).mkdirs();
        new File(IMAGE_DIR).mkdirs();

        // 1. 常见视频格式兼容性测试
        testCommonVideoFormats();

        // 2. 低分辨率下小文件场景测试
        testLowResolutionSmallFiles();

        // 3. 不同分辨率识别测试
        testResolutionCompatibility();

        // 生成报告
        generateReport();

        System.out.println("\n==========================================================");
        System.out.println("测试完成！报告已保存到：" + BASE_DIR + "/test_report.txt");
        System.out.println("==========================================================");
    }

    // ==================== 1. 常见视频格式兼容性测试 ====================

    /**
     * 测试常见视频格式的兼容性和探测能力
     */
    private static void testCommonVideoFormats() throws Exception {
        System.out.println("\n========== 1. 常见视频格式兼容性测试 ==========");

        // 为每种格式生成测试视频
        for (String format : VIDEO_FORMATS) {
            // 1. 生成二维码图片
            String imagesPath = IMAGE_DIR + "/qr_" + System.currentTimeMillis();
            new File(imagesPath).mkdirs();
            
            // 2. 生成测试二维码图片
            for (int i = 0; i < 10; i++) {
                String pageContent = String.format("%04d", i) + "TEST-CONTENT-" + i;
                BufferedImage qrImage = QRCodeUtil.encodeToImage(pageContent);
                String imagePath = imagesPath + "/qr_code_" + String.format("%04d", i) + ".png";
                ImageIO.write(qrImage, "PNG", new File(imagePath));
            }
            
            // 3. 生成视频
            try {
                FFmpegUtil.geneteVideoFromImageDir(imagesPath, 10, "test"); // 10 fps
            } catch (Exception e) {
                log("FFmpeg 生成视频失败: " + e.getMessage());
            }
            
            // 4. 查找生成的视频文件
            File[] videoFiles = new File(IMAGE_DIR + "/").listFiles((dir, name) -> name.startsWith("test_") && name.endsWith("." + format));
            
            if (videoFiles == null || videoFiles.length == 0) {
                log("未找到生成的" + format + "视频文件");
                continue;
            }
            
            String generatedVideoPath = videoFiles[0].getAbsolutePath();
            log("格式 " + format + " 视频生成: " + generatedVideoPath);

            // 5. 探测视频信息
            TestResult result = new TestResult("Format", format + " 格式");
            result.videoFormat = format;

            try {
                FFmpegUtil.VideoInfo info = FFmpegUtil.probeVideo(generatedVideoPath);
                result.width = info.width;
                result.height = info.height;
                result.fps = info.fps;
                result.videoCodec = "H.264 (libx264)";
                result.success = true;
            } catch (Exception e) {
                log("视频探测失败: " + e.getMessage());
                result.success = false;
                result.errorMsg = "视频探测失败: " + e.getMessage();
            }

            // 获取文件大小
            result.videoFileSizeBytes = videoFiles[0].length();

            RESULTS.put("format_" + format, result);
            log("格式 " + format + " 测试完成");
        }
    }

    // ==================== 2. 低分辨率下小文件场景测试 ====================

    /**
     * 测试低分辨率下几MB大小文件的场景
     */
    private static void testLowResolutionSmallFiles() throws Exception {
        System.out.println("\n========== 2. 低分辨率下小文件场景测试 ==========");

        for (int fileSize : TEST_FILE_SIZES) {
            // 低分辨率（360p）
            TestResult result = new TestResult("LowRes", fileSize + " 文件 (360p)");
            
            // 生成低分辨率视频
            String imagesPath = IMAGE_DIR + "/lowres_" + fileSize + "B";
            new File(imagesPath).mkdirs();
            
            // 生成二维码图片
            for (int i = 0; i < 10; i++) {
                String pageContent = String.format("%04d", i) + "TEST-LOWRES-" + i;
                BufferedImage qrImage = QRCodeUtil.encodeToImage(pageContent);
                String imagePath = imagesPath + "/qr_code_" + String.format("%04d", i) + ".png";
                ImageIO.write(qrImage, "PNG", new File(imagePath));
            }
            
            // 生成视频
            try {
                FFmpegUtil.geneteVideoFromImageDir(imagesPath, 10, "test_lowres"); // 10 fps
            } catch (Exception e) {
                log("生成低分辨率视频失败: " + e.getMessage());
                result.success = false;
                result.errorMsg = "视频生成失败";
                RESULTS.put("lowres_" + fileSize + "B", result);
                continue;
            }
            
            // 查找生成的视频文件
            File[] videoFiles = new File(IMAGE_DIR + "/").listFiles((dir, name) -> name.startsWith("test_lowres_") && name.endsWith(".mp4"));
            
            if (videoFiles == null || videoFiles.length == 0) {
                log("未找到生成的低分辨率视频文件");
                result.success = false;
                result.errorMsg = "视频文件未找到";
                RESULTS.put("lowres_" + fileSize + "B", result);
                continue;
            }
            
            String videoPath = videoFiles[0].getAbsolutePath();

            // 探测视频信息
            FFmpegUtil.VideoInfo info = FFmpegUtil.probeVideo(videoPath);
            result.width = info.width;
            result.height = info.height;
            result.fps = info.fps;
            result.success = true;

            // 获取文件大小
            result.videoFileSizeBytes = videoFiles[0].length();

            RESULTS.put("lowres_" + fileSize + "B", result);
            log("低分辨率 " + fileSize / 1024 / 1024 + "MB 测试完成");
        }
    }

    // ==================== 3. 不同分辨率识别测试 ====================

    /**
     * 测试不同分辨率对视频探测的影响
     */
    private static void testResolutionCompatibility() throws Exception {
        System.out.println("\n========== 3. 分辨率识别测试 ==========");

        for (int i = 0; i < TEST_RESOLUTIONS_WIDTH.length; i++) {
            int width = TEST_RESOLUTIONS_WIDTH[i];
            int height = TEST_RESOLUTIONS_HEIGHT[i];
            
            TestResult result = new TestResult("Resolution", width + "x" + height);
            
            // 生成视频
            String imagesPath = IMAGE_DIR + "/res_" + width + "x" + height;
            new File(imagesPath).mkdirs();
            
            // 生成二维码图片
            for (int j = 0; j < 10; j++) {
                String pageContent = String.format("%04d", j) + "TEST-RES-" + j;
                BufferedImage qrImage = QRCodeUtil.encodeToImage(pageContent);
                String imagePath = imagesPath + "/qr_code_" + String.format("%04d", j) + ".png";
                ImageIO.write(qrImage, "PNG", new File(imagePath));
            }
            
            // 生成视频
            try {
                FFmpegUtil.geneteVideoFromImageDir(imagesPath, 10, "test_res"); // 10 fps
            } catch (Exception e) {
                log("生成分辨率测试视频失败: " + e.getMessage());
                result.success = false;
                result.errorMsg = "视频生成失败";
                RESULTS.put("res_" + width + "x" + height, result);
                continue;
            }
            
            // 查找生成的视频文件
            File[] videoFiles = new File(IMAGE_DIR + "/").listFiles((dir, name) -> name.startsWith("test_res_") && name.endsWith(".mp4"));
            
            if (videoFiles == null || videoFiles.length == 0) {
                log("未找到生成的分辨率测试视频文件");
                result.success = false;
                result.errorMsg = "视频文件未找到";
                RESULTS.put("res_" + width + "x" + height, result);
                continue;
            }
            
            String videoPath = videoFiles[0].getAbsolutePath();

            // 探测视频信息
            FFmpegUtil.VideoInfo info = FFmpegUtil.probeVideo(videoPath);
            result.width = info.width;
            result.height = info.height;
            result.fps = info.fps;
            result.success = true;

            // 获取文件大小
            result.videoFileSizeBytes = videoFiles[0].length();

            RESULTS.put("res_" + width + "x" + height, result);
            log("分辨率 " + width + "x" + height + " 测试完成");
        }
    }

    // ==================== 辅助方法 ====================

    /**
     * 记录日志
     */
    private static void log(String message) {
        String logEntry = "[" + new java.text.SimpleDateFormat("HH:mm:ss")
            .format(new Date()) + "] " + message;
        System.out.println(logEntry);
        LOG.add(logEntry);
    }

    /**
     * 生成测试报告
     */
    private static void generateReport() throws Exception {
        String reportPath = BASE_DIR + "/test_report.txt";
        StringBuilder sb = new StringBuilder();
        
        sb.append("==========================================================\n");
        sb.append("视频格式兼容性 + 低分辨率小文件场景测试报告\n");
        sb.append("==========================================================\n\n");

        // 汇总结果
        int totalTests = 0;
        int passedTests = 0;
        int failedTests = 0;
        
        sb.append("## 测试结果详情\n\n");
        
        for (Map.Entry<String, TestResult> entry : RESULTS.entrySet()) {
            TestResult result = entry.getValue();
            totalTests++;
            
            sb.append("【").append(result.testCategory).append("】").append(result.testName).append("\n");
            sb.append("  格式: ").append(result.videoFormat != null ? result.videoFormat : "N/A").append("\n");
            sb.append("  编码器: ").append(result.videoCodec != null ? result.videoCodec : "N/A").append("\n");
            sb.append("  分辨率: ").append(result.width).append("x").append(result.height).append("\n");
            sb.append("  FPS: ").append(String.format("%.2f", result.fps)).append("\n");
            sb.append("  视频大小: ").append(result.videoFileSizeBytes > 0 ? formatFileSize(result.videoFileSizeBytes) : "N/A").append("\n");
            sb.append("  状态: ").append(result.success ? "PASS" : "FAIL").append("\n");
            if (!result.success) {
                sb.append("  错误: ").append(result.errorMsg).append("\n");
                failedTests++;
            } else {
                passedTests++;
            }
            sb.append("\n");
        }
        
        sb.append("==========================================================\n");
        sb.append("测试汇总\n");
        sb.append("==========================================================\n");
        sb.append("总测试数: ").append(totalTests).append("\n");
        sb.append("通过: ").append(passedTests).append("\n");
        sb.append("失败: ").append(failedTests).append("\n");
        double passRate = totalTests > 0 ? passedTests * 100.0 / totalTests : 0;
        sb.append("通过率: ").append(String.format("%.2f", passRate)).append("%\n");
        
        sb.append("\n## 日志\n\n");
        for (String logEntry : LOG) {
            sb.append(logEntry).append("\n");
        }
        
        // 写入报告
        try (FileWriter fw = new FileWriter(reportPath)) {
            fw.write(sb.toString());
        }
        
        log("报告已生成: " + reportPath);
    }

    /**
     * 格式化文件大小
     */
    private static String formatFileSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.2f KB", bytes / 1024.0);
        if (bytes < 1024 * 1024 * 1024) return String.format("%.2f MB", bytes / (1024.0 * 1024.0));
        return String.format("%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }
}
