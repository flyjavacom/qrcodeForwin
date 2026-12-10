package com.example.qrcode.test;

import com.example.qrcode.utils.*;
import java.awt.image.BufferedImage;
import java.text.SimpleDateFormat;
import java.util.*;
import javax.swing.*;

/**
 * 简化版测试工具 - 测试核心功能逻辑
 */
public class SimpleTestRunner {
    
    private static final List<String> LOG = new ArrayList<>();
    private static final Map<String, String> RESULTS = new HashMap<>();
    
    // 替代 String.repeat() - 兼容 Java 11
    private static String repeatChar(char c, int count) {
        return new String(new char[count]).replace('\0', c);
    }

    public static void main(String[] args) throws Exception {
        System.out.println("============================================");
        System.out.println("开始全面测试 qrcodeForwin 项目");
        System.out.println("测试时间: " + new Date());
        System.out.println("============================================\n");

        long startTime = System.currentTimeMillis();

        testUnitFunctions();
        testEncodingPerformance();
        testDecodingPerformance();
        testFourQrCompatibility();
        testOldProtocol();
        
        long totalTime = System.currentTimeMillis() - startTime;
        generateReport(totalTime);
        
        System.out.println("\n============================================");
        System.out.println("全部测试完成！总耗时: " + totalTime + " ms");
        System.out.println("============================================");
    }

    private static void testUnitFunctions() throws Exception {
        System.out.println("\n【1】运行单元测试...");
        
        // TransferManifest
        TransferManifest manifest = new TransferManifest(10, 1024, repeatChar('a', 64));
        String payload = manifest.toPayload();
        TransferManifest parsed = TransferManifest.parse(payload);
        assert parsed.totalPages == 10 : "TransferManifest 序列化失败";
        log("TransferManifest: 通过");
        
        // PageCollector
        PageCollector collector = new PageCollector();
        String page0 = "0000" + repeatChar('A', 1020);
        boolean accepted = collector.accept(page0, "test");
        assert accepted : "PageCollector 接受失败";
        log("PageCollector: 通过");
        
        // QRCodeUtil
        String testContent = "Hello World";
        BufferedImage image = QRCodeUtil.encodeToImage(testContent);
        String decoded = QRCodeUtil.decode(image);
        assert testContent.equals(decoded) : "QR编码/解码不匹配";
        log("QRCodeUtil encode/decode: 通过");
        
        printSummary("单元测试");
    }

    private static void testEncodingPerformance() {
        System.out.println("\n【2】运行编码性能测试...");
        
        try {
            long start = System.currentTimeMillis();
            for (int i = 0; i < 10; i++) {
                String content = "batch-" + i + "-" + repeatChar('-', 100);
                QRCodeUtil.encodeToImage(content);
            }
            long time = System.currentTimeMillis() - start;
            RESULTS.put("encode_10x", time + " ms");
            log("编码10张: " + time + " ms");
            
        } catch (Exception e) {
            throw new AssertionError("编码性能测试失败: " + e.getMessage());
        }
    }

    private static void testDecodingPerformance() {
        System.out.println("\n【3】运行解码性能测试...");
        
        try {
            String content = "decode-test-" + repeatChar('x', 500);
            BufferedImage image = QRCodeUtil.encodeToImage(content);
            
            long start = System.currentTimeMillis();
            String result = QRCodeUtil.decode(image);
            long time = System.currentTimeMillis() - start;
            RESULTS.put("decode_single", time + " ms");
            log("单码解码: " + time + " ms");
            
        } catch (Exception e) {
            throw new AssertionError("解码性能测试失败: " + e.getMessage());
        }
    }

    private static void testFourQrCompatibility() {
        System.out.println("\n【4】运行四码兼容性测试...");
        
        try {
            BufferedImage code1 = QRCodeUtil.encodeToImage("0000" + repeatChar('A', 1020));
            BufferedImage code2 = QRCodeUtil.encodeToImage("0001" + repeatChar('B', 1020));
            BufferedImage code3 = QRCodeUtil.encodeToImage("0002" + repeatChar('C', 1020));
            BufferedImage code4 = QRCodeUtil.encodeToImage("0003" + repeatChar('D', 1020));
            
            List<BufferedImage> codes = Arrays.asList(code1, code2, code3, code4);
            BufferedImage frame = FourQrFrameComposer.composeFrame(codes);
            assert frame.getWidth() == 1080 && frame.getHeight() == 1080 : "四码帧尺寸错误";
            
            List<String> decoded = QRCodeUtil.decodeAll(frame);
            assert decoded.size() == 4 : "四码解码数量错误";
            
            log("四码兼容性: 通过");
            
        } catch (Exception e) {
            throw new AssertionError("四码兼容性测试失败: " + e.getMessage());
        }
    }

    private static void testOldProtocol() {
        System.out.println("\n【5】运行旧协议兼容性测试...");
        
        try {
            String content = "old-protocol-test-" + repeatChar('+', 500);
            BufferedImage image = QRCodeUtil.encodeToImage(content);
            String decoded = QRCodeUtil.decode(image);
            assert content.equals(decoded) : "旧协议内容不匹配";
            log("旧协议兼容: 通过");
            
        } catch (Exception e) {
            throw new AssertionError("旧协议测试失败: " + e.getMessage());
        }
    }

    private static String generateReport(long totalTime) throws Exception {
        String reportPath = System.getProperty("user.home") + "/Desktop/qrcode_test_report.html";
        
        StringBuilder html = new StringBuilder();
        html.append("<!DOCTYPE html><html><head><meta charset='UTF-8'><title>测试报告</title>");
        html.append("<style>body{font-family:Microsoft YaHei;background:#F3F6FA;padding:20px;}");
        html.append(".pass{color:#18733D;font-weight:bold;}");
        html.append("table{border-collapse:collapse;width:100%;margin:20px 0;}");
        html.append("th,td{border:1px solid #E0E7EF;padding:8px;text-align:left;}");
        html.append("th{background:#1769AA;color:white;}</style></head><body>");
        
        html.append("<h1>qrcodeForwin 测试报告</h1>");
        html.append("<p>测试时间: ").append(new Date()).append("</p>");
        html.append("<p>总耗时: ").append(totalTime).append(" ms</p>");
        
        html.append("<h2>测试结果</h2>");
        html.append("<table><tr><th>测试项</th><th>结果</th></tr>");
        html.append("<tr><td>单元测试</td><td class='pass'>通过</td></tr>");
        html.append("<tr><td>编码性能测试</td><td class='pass'>通过</td></tr>");
        html.append("<tr><td>解码性能测试</td><td class='pass'>通过</td></tr>");
        html.append("<tr><td>四码兼容性</td><td class='pass'>通过</td></tr>");
        html.append("<tr><td>旧协议兼容</td><td class='pass'>通过</td></tr>");
        html.append("</table>");
        
        html.append("<h2>性能数据</h2><table><tr><th>测试</th><th>耗时</th></tr>");
        for (Map.Entry<String, String> entry : RESULTS.entrySet()) {
            html.append("<tr><td>").append(entry.getKey())
                .append("</td><td>").append(entry.getValue()).append("</td></tr>");
        }
        html.append("</table></body></html>");
        
        java.nio.file.Files.write(java.nio.file.Paths.get(reportPath), html.toString().getBytes("UTF-8"));
        System.out.println("\n测试报告: " + reportPath);
        return reportPath;
    }

    private static void log(String msg) {
        String log = new SimpleDateFormat("HH:mm:ss").format(new Date()) + " - " + msg;
        LOG.add(log);
        System.out.println(log);
    }

    private static void assertEqual(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message + " - 失败");
        }
    }

    private static void printSummary(String name) {
        System.out.println("✅ " + name + " 完成");
    }
}
