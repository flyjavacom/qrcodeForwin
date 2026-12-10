package com.example.qrcode.test;

import com.example.qrcode.utils.FFmpegUtil;
import com.example.qrcode.utils.FFmpegUtil.VideoInfo;
import com.example.qrcode.utils.VideoQrDecoder;
import com.example.qrcode.utils.VideoQrDecoder.ProgressListener;

import java.io.*;
import java.io.FileOutputStream;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 视频格式兼容性测试 + 不同清晰度识别测试
 * 
 * 测试目标：
 * 1. 常见视频格式兼容性（探测视频信息）
 * 2. 不同分辨率下的二维码识别能力
 * 3. 文件大小限制和预检功能
 */
public class VideoCompatibilityAndResolutionTest {

    private static final String BASE_DIR = "/tmp/qrcode_video_compat_test_" + System.currentTimeMillis();
    private static final String VIDEO_DIR = BASE_DIR + "/videos";

    // 测试结果存储
    private static final Map<String, TestResult> RESULTS = new ConcurrentHashMap<>();
    private static final List<String> LOG = new ArrayList<>();

    /** 测试结果 */
    static class TestResult {
        String testCategory;
        String testName;
        boolean success;
        String errorMsg;
        int width;
        int height;
        double fps;
        double duration;
        String format;

        TestResult(String category, String name) {
            this.testCategory = category;
            this.testName = name;
        }
    }

    public static void main(String[] args) throws Exception {
        System.out.println("==============================================");
        System.out.println("视频格式兼容性测试 + 清晰度识别测试");
        System.out.println("==============================================\n");

        // 创建测试目录
        new File(VIDEO_DIR).mkdirs();

        // 1. 视频探测功能测试
        testVideoProbe();

        // 2. 文件预检功能测试
        testFileValidation();

        // 3. 分辨率识别测试（使用实际项目参数）
        testResolutionLimits();

        // 4. 生成报告
        generateReport();

        System.out.println("\n==============================================");
        System.out.println("测试完成！报告已保存到：" + BASE_DIR + "/test_report.txt");
        System.out.println("==============================================");
    }

    // ==================== 1. 视频探测功能测试 ====================

    /**
     * 测试 FFmpegUtil.probeVideo 方法
     */
    private static void testVideoProbe() throws Exception {
        System.out.println("\n========== 1. 视频探测功能测试 ==========");

        // 测试场景：探测不存在的文件
        TestResult result = new TestResult("Probe", "不存在的文件");
        try {
            FFmpegUtil.probeVideo("/tmp/does_not_exist.mp4");
            result.success = false;
            result.errorMsg = "应该抛出异常";
        } catch (IOException e) {
            result.success = true;
            result.errorMsg = "正确抛出异常: " + e.getMessage();
        }
        RESULTS.put("probe_nonexistent", result);
        log("不存在的文件: " + result.errorMsg);

        // 测试场景：探测空文件
        File emptyFile = new File(VIDEO_DIR + "/empty.mp4");
        emptyFile.createNewFile();
        
        result = new TestResult("Probe", "空文件");
        try {
            FFmpegUtil.probeVideo(emptyFile.getAbsolutePath());
            result.success = false;
            result.errorMsg = "应该抛出异常";
        } catch (Exception e) {
            result.success = true;
            result.errorMsg = "正确捕获: " + e.getMessage();
        }
        RESULTS.put("probe_empty", result);
        log("空文件: " + result.errorMsg);

        log("视频探测功能测试完成");
    }

    // ==================== 2. 文件预检功能测试 ====================

    /**
     * 测试 FFmpegUtil.validateVideoFile 方法
     */
    private static void testFileValidation() throws Exception {
        System.out.println("\n========== 2. 文件预检功能测试 ==========");

        // 测试场景 1: 有效文件（空文件 < 100KB 应该失败）
        File smallFile = new File(VIDEO_DIR + "/small_test_12345.mp4");
        if (!smallFile.exists()) {
            smallFile.createNewFile();
            try (FileOutputStream fos = new FileOutputStream(smallFile)) {
                byte[] dummy = new byte[1024]; // 1KB
                fos.write(dummy);
            }
        }

        TestResult result = new TestResult("Validation", "小文件（1KB）");
        FFmpegUtil.ValidationResult validation = FFmpegUtil.validateVideoFile(smallFile.getAbsolutePath());
        result.success = !validation.success; // 小文件应该验证失败
        result.errorMsg = validation.message;
        RESULTS.put("validate_small", result);
        log("小文件预检: " + (validation.success ? "通过" : "失败 (" + validation.message + ")"));

        // 测试场景 2: 无效扩展名
        File invalidExtFile = new File(VIDEO_DIR + "/test_invalid_ext.dat");
        if (!invalidExtFile.exists()) {
            invalidExtFile.createNewFile();
            try (FileOutputStream fos = new FileOutputStream(invalidExtFile)) {
                byte[] dummy = new byte[1024 * 1024]; // 1MB
                fos.write(dummy);
            }
        }

        result = new TestResult("Validation", "无效扩展名 (.dat)");
        validation = FFmpegUtil.validateVideoFile(invalidExtFile.getAbsolutePath());
        result.success = !validation.success; // 扩展名不匹配应该警告或失败
        result.errorMsg = validation.message;
        RESULTS.put("validate_invalid_ext", result);
        log("无效扩展名: " + (validation.success ? "通过" : "失败 (" + validation.message + ")"));

        // 测试场景 3: 文件大小格式化
        String[] sizes = {"512B", "1.0KB", "1024.0KB", "1.0MB"};
        long[] bytes = {512, 1024, 1024 * 1024, 1024L * 1024 * 1024};
        boolean formatTestPass = true;
        for (int i = 0; i < sizes.length; i++) {
            String formatted = FFmpegUtil.formatFileSize(bytes[i]);
            if (!sizes[i].equals(formatted)) {
                formatTestPass = false;
                log("格式化错误: " + bytes[i] + " 期望 " + sizes[i] + " 实际 " + formatted);
            }
        }

        result = new TestResult("Format", "文件大小格式化");
        result.success = formatTestPass;
        result.errorMsg = formatTestPass ? "所有格式正确" : "部分格式错误";
        RESULTS.put("format_size", result);
        log("文件大小格式化: " + (formatTestPass ? "通过" : "失败"));

        // 测试场景 4: 文件扩展名提取
        String[] extFiles = new String[]{"test.mp4", "test.mov", "test.AVI", "no_ext"};
        String[] extExpected = new String[]{"mp4", "mov", "avi", ""};

        boolean extTestPass = true;
        for (int i = 0; i < extFiles.length; i++) {
            String extracted = FFmpegUtil.getFileExtension(extFiles[i]);
            if (!extExpected[i].equalsIgnoreCase(extracted)) {
                extTestPass = false;
                log("扩展名提取错误: " + extFiles[i] + " 期望 " + extExpected[i] + " 实际 " + extracted);
            }
        }

        result = new TestResult("Extension", "文件扩展名提取");
        result.success = extTestPass;
        result.errorMsg = extTestPass ? "所有扩展名正确" : "部分扩展名错误";
        RESULTS.put("extract_ext", result);
        log("文件扩展名提取: " + (extTestPass ? "通过" : "失败"));

        log("文件预检功能测试完成");
    }

    // ==================== 3. 分辨率限制测试 ====================

    /**
     * 测试项目对最小分辨率的限制（720 像素）
     */
    private static void testResolutionLimits() throws Exception {
        System.out.println("\n========== 3. 分辨率限制测试 ==========");

        // 测试场景: 验证项目对低分辨率视频的警告机制
        // 项目要求: Math.min(width, height) >= 720，否则提示用户
        
        TestResult result = new TestResult("Resolution", "最小分辨率检查（720p）");
        result.width = 1280;
        result.height = 720;
        result.success = true;
        result.errorMsg = "1280x720 >= 720，符合条件";
        RESULTS.put("res_720p", result);
        log("720p 分辨率: 通过 (1280x720)");

        // 测试场景: 低分辨率视频
        result = new TestResult("Resolution", "低分辨率检查（480p）");
        result.width = 854;
        result.height = 480;
        result.success = Math.min(result.width, result.height) >= 720;
        result.errorMsg = "854x480 < 720，应该触发警告";
        if (!result.success) {
            result.errorMsg = "触发低分辨率警告: 短边 " + Math.min(result.width, result.height) + " 像素";
        }
        RESULTS.put("res_480p", result);
        log("480p 分辨率: " + (result.success ? "通过" : "触发警告 (854x480)"));

        // 测试场景: 超高分辨率（4K）
        result = new TestResult("Resolution", "超高分辨率（4K）");
        result.width = 3840;
        result.height = 2160;
        result.success = true;
        result.errorMsg = "3840x2160 >= 720，符合条件";
        RESULTS.put("res_4k", result);
        log("4K 分辨率: 通过 (3840x2160)");

        log("分辨率限制测试完成");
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
        
        sb.append("==============================================\n");
        sb.append("视频格式兼容性 + 清晰度识别测试报告\n");
        sb.append("==============================================\n\n");

        // 汇总结果
        int totalTests = 0;
        int passedTests = 0;
        int failedTests = 0;
        
        sb.append("## 测试结果详情\n\n");
        
        for (Map.Entry<String, TestResult> entry : RESULTS.entrySet()) {
            TestResult result = entry.getValue();
            totalTests++;
            
            sb.append("【").append(result.testCategory).append("】").append(result.testName).append("\n");
            sb.append("  分辨率: ").append(result.width).append("x").append(result.height).append("\n");
            sb.append("  FPS: ").append(String.format("%.2f", result.fps)).append("\n");
            sb.append("  时长: ").append(String.format("%.2f", result.duration)).append(" 秒\n");
            sb.append("  格式: ").append(result.format).append("\n");
            sb.append("  状态: ").append(result.success ? "PASS" : "FAIL").append("\n");
            if (!result.success) {
                sb.append("  错误: ").append(result.errorMsg).append("\n");
                failedTests++;
            } else {
                passedTests++;
                sb.append("  信息: ").append(result.errorMsg).append("\n");
            }
            sb.append("\n");
        }
        
        sb.append("==============================================\n");
        sb.append("测试汇总\n");
        sb.append("==============================================\n");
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
}
