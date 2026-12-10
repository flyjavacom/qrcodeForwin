package com.example.qrcode.test;

import com.example.qrcode.utils.FFmpegUtil;
import com.example.qrcode.utils.VideoQrDecoder;

import java.io.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 真实视频测试 - 测试 /Users/pengwancheng/soft/文件传输解析 下的所有视频
 */
public class RealVideoTest {

    private static final String VIDEO_DIR = "/Users/pengwancheng/soft/文件传输解析";
    private static final String OUTPUT_DIR = "/tmp/qrcode_real_video_test_";

    private static final Map<String, VideoTestResult> RESULTS = new ConcurrentHashMap<>();
    private static final List<String> LOG = new ArrayList<>();

    static class VideoTestResult {
        String videoPath;
        String directory;
        String fileName;
        long fileSizeBytes;
        int width;
        int height;
        double fps;
        double duration;
        long probeTimeMs;
        long decodingTimeMs;
        boolean probeSuccess;
        boolean decodingSuccess;
        String errorMsg;

        VideoTestResult(String path) {
            this.videoPath = path;
            this.fileName = new File(path).getName();
            this.directory = new File(path).getParentFile().getName();
        }
    }

    public static void main(String[] args) throws Exception {
        System.out.println("==========================================================");
        System.out.println("  真实视频测试 - 文件传输解析目录");
        System.out.println("  测试时间: " + new Date());
        System.out.println("==========================================================\n");

        // 1. 查找所有视频文件
        List<String> videoFiles = findVideoFiles(VIDEO_DIR);
        System.out.println("找到 " + videoFiles.size() + " 个视频文件:\n");

        // 2. 测试每个视频
        for (String videoPath : videoFiles) {
            testVideo(videoPath);
        }

        // 3. 生成报告
        generateReport(videoFiles.size());

        System.out.println("\n==========================================================");
        System.out.println("测试完成！");
        System.out.println("==========================================================");
    }

    /**
     * 查找所有视频文件
     */
    private static List<String> findVideoFiles(String dir) throws Exception {
        List<String> videoFiles = new ArrayList<>();
        File[] files = new File(dir).listFiles();

        for (File file : files) {
            if (file.isDirectory()) {
                // 递归查找子目录
                videoFiles.addAll(findVideoFiles(file.getAbsolutePath()));
            } else if (file.isFile() && isVideoFile(file.getName())) {
                videoFiles.add(file.getAbsolutePath());
                log("发现视频: " + file.getName() + " (" + formatFileSize(file.length()) + ")");
            }
        }

        return videoFiles;
    }

    /**
     * 判断是否为视频文件
     */
    private static boolean isVideoFile(String name) {
        return name.endsWith(".mp4") || name.endsWith(".mov") || name.endsWith(".webm") ||
               name.endsWith(".avi") || name.endsWith(".flv");
    }

    /**
     * 测试单个视频
     */
    private static void testVideo(String videoPath) throws Exception {
        System.out.println("\n========== 测试: " + new File(videoPath).getName() + " ==========");

        VideoTestResult result = new VideoTestResult(videoPath);
        result.fileSizeBytes = new File(videoPath).length();

        // 1. 探测视频信息
        long startTime = System.currentTimeMillis();
        try {
            FFmpegUtil.VideoInfo info = FFmpegUtil.probeVideo(videoPath);
            result.width = info.width;
            result.height = info.height;
            result.fps = info.fps;
            result.duration = info.durationSeconds;
            result.probeTimeMs = System.currentTimeMillis() - startTime;
            result.probeSuccess = true;
            log("✅ 探测成功: " + info.width + "x" + info.height + " @ " + String.format("%.2f", info.fps) + " FPS, 时长 " + String.format("%.1f", info.durationSeconds) + "s");
        } catch (Exception e) {
            result.probeTimeMs = System.currentTimeMillis() - startTime;
            result.probeSuccess = false;
            result.errorMsg = "探测失败: " + e.getMessage();
            log("❌ 探测失败: " + e.getMessage());
            RESULTS.put(videoPath, result);
            return;
        }

        // 2. 解码测试
        String outputPath = OUTPUT_DIR + new File(videoPath).getName().replace(".", "_") + "_" + System.currentTimeMillis();
        new File(outputPath).mkdirs();

        startTime = System.currentTimeMillis();
        try {
            VideoQrDecoder.videoToFile(videoPath, outputPath, 30, new VideoQrDecoder.ProgressListener() {
                public void onProgress(String message, int percent) {
                    // 进度回调
                }
            });
            result.decodingTimeMs = System.currentTimeMillis() - startTime;
            result.decodingSuccess = true;
            log("✅ 解码成功: 耗时 " + result.decodingTimeMs + " ms");
        } catch (Exception e) {
            result.decodingTimeMs = System.currentTimeMillis() - startTime;
            result.decodingSuccess = false;
            result.errorMsg = "解码失败: " + e.getMessage();
            log("❌ 解码失败: " + e.getMessage());
        }

        RESULTS.put(videoPath, result);
    }

    /**
     * 生成测试报告
     */
    private static void generateReport(int totalVideos) throws Exception {
        String reportPath = "/tmp/qrcode_real_video_report.txt";
        StringBuilder sb = new StringBuilder();

        sb.append("==========================================================\n");
        sb.append("真实视频测试报告 - 文件传输解析目录\n");
        sb.append("测试时间: " + new Date() + "\n");
        sb.append("==========================================================\n\n");

        int probeSuccessCount = 0;
        int decodeSuccessCount = 0;
        long totalProbeTime = 0;
        long totalDecodeTime = 0;

        sb.append("## 测试详情\n\n");

        for (Map.Entry<String, VideoTestResult> entry : RESULTS.entrySet()) {
            VideoTestResult result = entry.getValue();
            sb.append("【").append(result.directory).append("】").append(result.fileName).append("\n");
            sb.append("  路径: ").append(result.videoPath).append("\n");
            sb.append("  大小: ").append(formatFileSize(result.fileSizeBytes)).append("\n");
            sb.append("  分辨率: ").append(result.width).append("x").append(result.height).append("\n");
            sb.append("  FPS: ").append(String.format("%.2f", result.fps)).append("\n");
            sb.append("  时长: ").append(String.format("%.1f", result.duration)).append(" 秒\n");
            sb.append("  探测耗时: ").append(result.probeTimeMs).append(" ms").append(" (").append(result.probeSuccess ? "✅" : "❌").append(")\n");
            sb.append("  解码耗时: ").append(result.decodingTimeMs).append(" ms").append(" (").append(result.decodingSuccess ? "✅" : "❌").append(")\n");
            if (!result.probeSuccess || !result.decodingSuccess) {
                sb.append("  错误: ").append(result.errorMsg).append("\n");
            }
            sb.append("\n");

            if (result.probeSuccess) {
                probeSuccessCount++;
                totalProbeTime += result.probeTimeMs;
            }
            if (result.decodingSuccess) {
                decodeSuccessCount++;
                totalDecodeTime += result.decodingTimeMs;
            }
        }

        sb.append("==========================================================\n");
        sb.append("测试汇总\n");
        sb.append("==========================================================\n");
        sb.append("总视频数: ").append(totalVideos).append("\n");
        sb.append("探测成功: ").append(probeSuccessCount).append(" (" + String.format("%.1f", probeSuccessCount * 100.0 / totalVideos) + "%)\n");
        sb.append("解码成功: ").append(decodeSuccessCount).append(" (" + String.format("%.1f", decodeSuccessCount * 100.0 / totalVideos) + "%)\n");
        sb.append("平均探测耗时: ").append(totalVideos > 0 ? String.format("%.0f", totalProbeTime * 1.0 / totalVideos) : "0").append(" ms\n");
        sb.append("平均解码耗时: ").append(totalVideos > 0 ? String.format("%.0f", totalDecodeTime * 1.0 / totalVideos) : "0").append(" ms\n");
        sb.append("总耗时: ").append(totalProbeTime + totalDecodeTime).append(" ms\n");

        sb.append("\n## 日志\n\n");
        for (String logEntry : LOG) {
            sb.append(logEntry).append("\n");
        }

        try (FileWriter fw = new FileWriter(reportPath)) {
            fw.write(sb.toString());
        }

        log("报告已生成: " + reportPath);
    }

    private static String formatFileSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.2f MB", bytes / (1024.0 * 1024.0));
        if (bytes < 1024 * 1024 * 1024) return String.format("%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
        return String.format("%.2f TB", bytes / (1024.0 * 1024.0 * 1024.0 * 1024.0));
    }

    private static void log(String message) {
        String logEntry = "[" + new java.text.SimpleDateFormat("HH:mm:ss").format(new Date()) + "] " + message;
        System.out.println(logEntry);
        LOG.add(logEntry);
    }
}
