package com.example.qrcode.utils;


import boofcv.abst.fiducial.QrCodeDetector;
import boofcv.alg.fiducial.qrcode.QrCode;
import boofcv.alg.fiducial.qrcode.QrCodeEncoder;
import boofcv.alg.fiducial.qrcode.QrCodeGeneratorImage;
import boofcv.factory.fiducial.FactoryFiducial;
import boofcv.io.image.ConvertBufferedImage;
import boofcv.struct.image.GrayU8;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 基于 BoofCV 的二维码编解码工具类。
 * <p>
 * BoofCV 是轻量级计算机视觉库，其 QR 码检测速度快（≈51ms/帧）、成功率较高（≈80%），
 * 适合作为视频帧的第一识别引擎。编码侧使用 QR Code Encoder 生成标准 QR 码图像。
 * </p>
 *
 * @see <a href="https://bobjoft.github.io/BoofCV/">BoofCV 官方文档</a>
 */
public class QRCodeUtilForBoofcv {

    /** 单个二维码在整帧中的定位区域及 BoofCV 单码解码结果。
     * @param bounds 二维码在整帧中的边界框（矩形区域）
     * @param text  该二维码区域解码出的文本内容 */
    public static class QrRegion {
        public final Rectangle bounds;
        public final String text;

        QrRegion(Rectangle bounds, String text) {
            this.bounds = bounds;
            this.text = text;
        }
    }

    /**
     * 将字符串内容生成为二维码图片文件（PNG 格式）。
     * 自动创建父目录，使用 BoofCV 的 QR Code Encoder 进行编码。
     * @param contents 要编码的字符串内容
     * @param filePath 输出文件的完整路径
     * @throws IOException 文件写入失败时抛出
     */
    public static void encode(String contents, String filePath) throws IOException {
        BufferedImage image = encodeToImage(contents);
        ImageIO.write(image, "png", Files.newOutputStream(Paths.get(filePath)));
    }

    /**
     * 将字符串编码为 BoofCV 格式的二维码图像。
     * 使用中等容错级别（ErrorLevel.M），模块像素大小为 20。
     * @param contents 要编码的字符串内容
     * @return 生成的 BufferedImage（灰度图）
     */
    public static BufferedImage encodeToImage(String contents) {
        // 构建 QR 码：中等容错级别，自动模式编码内容
        QrCode qr = new QrCodeEncoder().
                setError(QrCode.ErrorLevel.M).
                addAutomatic(contents).fixate();

        // 渲染：每个模块 20 像素，输出灰度图
        QrCodeGeneratorImage render = new QrCodeGeneratorImage(/* pixel per module */ 20);

        render.render(qr);

        return ConvertBufferedImage.convertTo(render.getGray(), null);
    }



    /**
     * 从文件路径解析 QR 码：先读成 BufferedImage，再调用内存解码。
     * @param filePath 二维码图片的完整路径
     * @return 解码出的文本内容；文件读取失败或无二维码时返回 null
     * @throws IOException 文件读取异常时抛出
     */
    public static String decode(String filePath) throws IOException {
        BufferedImage image = ImageIO.read(new File(filePath));
        if (image == null) {
            return null;
        }
        return decode(image);
    }

    /**
     * 线程本地检测器持有者：BoofCV 检测器初始化开销大（≈340ms），
     * 每个线程各持一个实例，复用检测器可将单次检测耗时降至 ≈51ms。
     * 使用 ThreadLocal 而非全局单例，避免多线程共享同一检测器实例的线程安全问题。
     */
    private static final ThreadLocal<QrCodeDetector<GrayU8>> DETECTOR_HOLDER =
            ThreadLocal.withInitial(() -> FactoryFiducial.qrcode(null, GrayU8.class));

    /**
     * 检测结果数据载体：包含解码出的文本内容和检测到的二维码区域个数。
     * <p>
     * {@code detectionCount > 0 && message == null} 表示画面中确实存在二维码但内容解析失败，
     * 这种画面值得调用更重的引擎（如 OpenCV）再试一次。
     * </p>
     */
    public static class DetectResult {
        /** 成功解码出的文本内容；null 表示未成功解码 */
        public final String message;
        /** 在画面中检测到的二维码区域个数 */
        public final int detectionCount;

        public DetectResult(String message, int detectionCount) {
            this.message = message;
            this.detectionCount = detectionCount;
        }
    }

    /**
     * 从内存图像解析 QR 码，返回第一解码结果。
     * 内部调用 {@link #detect(BufferedImage)} 获取完整检测结果。
     * @param image 待解码的内存图像
     * @return 解码出的文本内容；无二维码时返回 null
     */
    public static String decode(BufferedImage image) {
        return detect(image).message;
    }

    /**
     * 完整的 BoofCV 检测 + 解码流程：检测所有二维码区域并逐个解码。
     * 使用线程本地检测器避免重复初始化开销。
     * @param image 待检测解码的内存图像
     * @return 检测结果（文本内容 + 区域个数）
     */
    public static DetectResult detect(BufferedImage image) {
        if (image == null) {
            return new DetectResult(null, 0);
        }
        // 将 BufferedImage 转换为 BoofCV 的 8 位灰度图（GrayU8）
        GrayU8 input = ConvertBufferedImage.convertFrom(image, (GrayU8) null);

        // 复用当前线程的检测器实例
        QrCodeDetector<GrayU8> detector = DETECTOR_HOLDER.get();

        // 执行二维码检测
        detector.process(input);

        // 遍历所有检测到的 QR 码，拼接其解码文本
        List<QrCode> detections = detector.getDetections();
        StringBuilder sb = new StringBuilder();
        for (QrCode qr : detections)
            // The message encoded in the marker
            sb.append(qr.message);
        return new DetectResult(sb.toString(), detections.size());
    }

    /**
     * 定位整帧中的所有二维码区域，返回每个区域的边界框和解码文本。
     * 边界框来自 QR 码自身的定位图形（三个角标），四码画面中额外绘制的定位标记
     * 仅用于提示布局，裁剪时仍以实测的码框为准。
     * @param image 待检测的图像
     * @return 二维码区域列表；无二维码时返回空列表
     */
    public static List<QrRegion> findQrRegions(BufferedImage image) {
        if (image == null) {
            return Collections.emptyList();
        }
        GrayU8 input = ConvertBufferedImage.convertFrom(image, (GrayU8) null);
        QrCodeDetector<GrayU8> detector = DETECTOR_HOLDER.get();
        detector.process(input);
        List<QrCode> detections = detector.getDetections();
        List<QrRegion> regions = new ArrayList<>(detections.size());
        for (QrCode qr : detections) {
            // 跳过定位信息不完整的检测结果
            if (qr.bounds == null || qr.bounds.size() < 4) {
                continue;
            }
            // 计算包围盒的 min/max 坐标
            double minX = Double.POSITIVE_INFINITY;
            double minY = Double.POSITIVE_INFINITY;
            double maxX = Double.NEGATIVE_INFINITY;
            double maxY = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < qr.bounds.size(); i++) {
                minX = Math.min(minX, qr.bounds.get(i).x);
                minY = Math.min(minY, qr.bounds.get(i).y);
                maxX = Math.max(maxX, qr.bounds.get(i).x);
                maxY = Math.max(maxY, qr.bounds.get(i).y);
            }
            // 裁剪到图像范围内（x2/y2 取 ceil 确保包含完整边界）
            int x1 = Math.max(0, (int) Math.floor(minX));
            int y1 = Math.max(0, (int) Math.floor(minY));
            int x2 = Math.min(image.getWidth(), (int) Math.ceil(maxX) + 1);
            int y2 = Math.min(image.getHeight(), (int) Math.ceil(maxY) + 1);
            if (x2 > x1 && y2 > y1) {
                regions.add(new QrRegion(new Rectangle(x1, y1, x2 - x1, y2 - y1), qr.message));
            }
        }
        return regions;
    }

    public static void main(String[] args) throws IOException {
        String filePath = "C:\\soft\\tesseract-ocr\\text\\temp_qr_codes/qr_code_35.png";
        String decode =decode(filePath);

        System.out.println("解析结果=" + decode);

    }
}

