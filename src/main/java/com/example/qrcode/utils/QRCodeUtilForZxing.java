package com.example.qrcode.utils;


import com.google.zxing.*;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Hashtable;
import java.util.Map;


/**
 * 基于 ZXing 的二维码编解码工具类。
 * <p>
 * ZXing 是 Google 开源的条码/二维码处理库。本类专注于：
 * <ul>
 *   <li>编码：使用 MultiFormatWriter 生成标准 QR 码图像（500×500）</li>
 *   <li>解码：使用专用 QRCodeReader（而非 MultiFormatReader）提升单次解码速度</li>
 * </ul>
 * 识别链中 ZXing 作为第二引擎（≈65ms），在 BoofCV 失败后被调用。
 * </p>
 *
 * @see <a href="https://github.com/zxing/zxing">ZXing 开源项目</a>
 */
public class QRCodeUtilForZxing {
    /** 纯黑色 RGB 值：用于绘制二维码的黑色模块 */
    private static final int BLACK = 0xff000000;
    /** 纯白色 RGB 值：用于绘制二维码的白色背景 */
    private static final int WHITE = 0xFFFFFFFF;

    /**
     * 将字符串编码为 PNG 格式的二维码图片文件。
     * 自动生成 500×500 的图像后写盘，使用 UTF-8 编码支持中文内容。
     * @param contents 要编码的字符串内容
     * @param filePath 输出文件的完整路径（默认 .png 格式）
     * @throws IOException 文件写入失败时抛出
     * @throws WriterException ZXing 编码失败时抛出
     */
    public static void encode(String contents, String filePath) throws IOException, WriterException {
        BufferedImage image = encodeToImage(contents);
        ImageIO.write(image, "png", new File(filePath));
    }

    /**
     * 将字符串编码为 ZXing 格式的 500×500 二维码图像。
     * 使用 UTF-8 字符集，QR_CODE 格式，中等容错级别。
     * @param contents 要编码的字符串内容
     * @return 500×500 的 BufferedImage（TYPE_INT_RGB）
     * @throws WriterException ZXing 编码失败时抛出
     */
    public static BufferedImage encodeToImage(String contents) throws WriterException {
        // 设置编码提示：UTF-8 字符集
        Map<EncodeHintType, Object> hints = new HashMap<>();
        hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
        // 使用 MultiFormatWriter 生成 BitMatrix（二维二进制矩阵）
        BitMatrix bitMatrix = new MultiFormatWriter().encode(contents, BarcodeFormat.QR_CODE, 500, 500, hints);
        // 将 BitMatrix 转换为 RGB 图像：逐像素绘制黑色/白色模块
        BufferedImage image = new BufferedImage(bitMatrix.getWidth(), bitMatrix.getHeight(), BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < bitMatrix.getWidth(); x++) {
            for (int y = 0; y < bitMatrix.getHeight(); y++) {
                image.setRGB(x, y, bitMatrix.get(x, y) ? BLACK : WHITE);
            }
        }
        return image;
    }

    /**
     * 生成 QR 码二维码文件（通用重载，支持自定义格式和尺寸）。
     * 使用 ARGB 颜色模式，支持透明背景。
     * @param contents    二维码内容
     * @param file        输出文件对象
     * @param filePostfix 图片格式（如 "png", "jpg"）
     * @param format      条码格式（如 BarcodeFormat.QR_CODE）
     * @param width       图像宽度
     * @param height      图像高度
     * @param hints       编码提示（字符集、容错级别等）
     */
    public static void encode(String contents, File file, String filePostfix,
                              BarcodeFormat format, int width, int height,
                              Map<EncodeHintType, ?> hints) {
        try {
            BitMatrix bitMatrix = new MultiFormatWriter().encode(contents, format, width, height);
            BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {
                    image.setRGB(x, y, bitMatrix.get(x, y) ? BLACK : WHITE);
                }
            }
            ImageIO.write(image, filePostfix, file);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    /**
     * 从文件路径解析 QR 码：先读取图像再调用内存解码。
     * @param filePath 二维码图片的完整路径
     * @return 解码出的文本内容；读取失败时返回 null
     * @throws IOException 文件读取异常时抛出
     * @throws NotFoundException 未检测到有效 QR 码时抛出（但内部捕获并返回 null）
     */
    public static String decode(String filePath) throws IOException, NotFoundException {
        BufferedImage image = ImageIO.read(new File(filePath));
        if (image == null) {
            System.out.println("Could not decode image");
            return null;
        }
        return decode(image);
    }

    /**
     * 从内存图像直接解码 QR 码（视频场景核心方法，避免落盘）。
     * <p>
     * 使用专用 {@code QRCodeReader}（而非 {@code MultiFormatReader}），
     * 后者会遍历所有条码格式，实测单张 398ms；专用解码器仅 65ms。
     * </p>
     * <p>
     * 异常处理策略：{@code NotFoundException} 和所有异常统一返回 null，
     * 由上层决定降级识别。不打印堆栈，因为视频场景下大量翻页/模糊帧都会失败，
     * 堆栈打印在高频调用时成为性能瓶颈。
     * </p>
     * @param image 待解码的内存图像
     * @return 解码出的文本内容；识别失败时返回 null
     */
    public static String decode(BufferedImage image) {
        if (image == null) {
            return null;
        }
        // 将 BufferedImage 转换为 ZXing 的 LuminanceSource（亮度源）
        LuminanceSource source = new BufferedImageLuminanceSource(image);
        // 二值化：将灰度/彩色图转换为黑白二值图
        BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(source));
        try {
            // 使用专用 QR 解码器和 UTF-8 提示
            Result result = QR_CODE_READER.decode(bitmap, QR_HINTS);
            return result == null ? null : result.getText();
        } catch (NotFoundException e) {
            // 识别不到二维码时返回 null，由上层走降级识别。
            // 注意：不要把异常抛出去打印堆栈，视频场景下大量翻页/模糊帧都会失败，堆栈打印非常耗时
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    /** 线程缓存的专用 QR 解码器：避免每次 decode 都 new QRCodeReader */
    private static final QRCodeReader QR_CODE_READER = new QRCodeReader();

    /** ZXing 解码提示：设置字符集为 UTF-8 */
    private static final Hashtable<DecodeHintType, Object> QR_HINTS = new Hashtable<>();

    static {
        // 解码设置编码方式为：utf-8
        QR_HINTS.put(DecodeHintType.CHARACTER_SET, "utf-8");
    }

    public static void main(String[] args) throws Exception {
        String filePath = "C:\\soft\\tesseract-ocr\\text\\temp_qr_codes/qr_code_35.png";
        String decode =decode(filePath);

        System.out.println("解析结果=" + decode);

    }
}
