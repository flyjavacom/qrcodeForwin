package com.example.qrcode.utils;

import com.google.zxing.NotFoundException;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.awt.Rectangle;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.nio.file.Files;
import java.nio.file.Paths;

/**
 * 二维码编解码统一入口：封装 ZXing、BoofCV、OpenCV WeChatQRCode 三个引擎的调用。
 * <p>
 * 编码侧按优先级回退：ZXing → BoofCV → 抛出异常。
 * 解码侧按实测耗时排序：BoofCV(≈65ms) → ZXing(≈65ms) → OpenCV(≈249ms)。
 * 非稳定帧（翻页过渡）只跑 BoofCV 快速试一次；稳定帧和"有码但未解出"的帧走完整链。
 * </p>
 *
 * @see QRCodeUtilForZxing
 * @see QRCodeUtilForBoofcv
 * @see QRCodeUtilForOpencv
 */
public class QRCodeUtil {

    /** OpenCV WeChatQRCode 引擎是否可用（LinkageError 时置 false，避免反复尝试） */
    private static volatile boolean openCvDecoderAvailable = true;

    /** 一页二维码的有效内容长度下限：长度小于此值的解码结果视为无效（防止误识） */
    private static final int MIN_VALID_LENGTH = 20;

    /**
     * 将字符串编码为二维码图像（内存模式）。
     * 回退策略：ZXing → BoofCV → 抛出 IOException。
     * @param contents 要编码的字符串内容
     * @return 500×500 的 BufferedImage（TYPE_INT_RGB）
     * @throws IOException 所有引擎都失败时抛出
     */
    public static BufferedImage encodeToImage(String contents) throws IOException {
        try {
            return QRCodeUtilForZxing.encodeToImage(contents);
        } catch (Exception zxingError) {
            System.err.println("ZXing 内存二维码生成失败，改用 BoofCV，原因：" + zxingError.getMessage());
            try {
                return QRCodeUtilForBoofcv.encodeToImage(contents);
            } catch (Exception boofcvError) {
                boofcvError.addSuppressed(zxingError);
                throw new IOException("二维码图像生成失败", boofcvError);
            }
        }
    }

    /**
     * 将文本内容生成为二维码图片文件。
     * 自动创建父目录，回退策略：ZXing → BoofCV。
     * @param contents 要编码的文本内容
     * @param filePath 输出文件完整路径（默认 .png 格式）
     * @throws IOException 编码失败或文件写入失败时抛出
     */
    public static void encode(String contents, String filePath) throws IOException {
        java.nio.file.Path output = Paths.get(filePath).toAbsolutePath();
        java.nio.file.Path parent = output.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        try {
            QRCodeUtilForZxing.encode(contents,filePath);
        } catch (Exception zxingError) {
            System.err.println("ZXing 生成二维码失败，改用 BoofCV：" + filePath + "，原因：" + zxingError.getMessage());
            try {
                QRCodeUtilForBoofcv.encode(contents,filePath);
            } catch (Exception boofcvError) {
                boofcvError.addSuppressed(zxingError);
                if (boofcvError instanceof IOException) {
                    throw (IOException) boofcvError;
                }
                throw new IOException("二维码图片生成失败：" + filePath, boofcvError);
            }
        }
    }

    /**
     * 解码单帧图像中的一个或多个二维码（区域分割 + 逐区解码）。
     * <p>
     * 流程：BoofCV 定位区域 → 逐个区域裁剪解码 → BoofCV 已解出的文本作为兜底。
     * 如果只检测到 ≤1 个二维码区域，则走单码解码路径。
     * </p>
     * @param image 待解码的图像
     * @return 解码结果的文本列表；解码失败或无二维码时返回空列表
     */
    public static List<String> decodeAll(BufferedImage image) {
        if (image == null) {
            return java.util.Collections.emptyList();
        }
        List<QRCodeUtilForBoofcv.QrRegion> regions = QRCodeUtilForBoofcv.findQrRegions(image);
        if (regions.size() <= 1) {
            String text = decode(image);
            if ((text == null || text.isEmpty()) && !regions.isEmpty()) {
                text = regions.get(0).text;
            }
            if (text == null || text.isEmpty()) {
                return java.util.Collections.emptyList();
            }
            return java.util.Collections.singletonList(text);
        }

        List<String> results = new ArrayList<>(regions.size());
        List<QRCodeUtilForBoofcv.QrRegion> ordered = new ArrayList<>(regions);
        ordered.sort(Comparator.comparingInt((QRCodeUtilForBoofcv.QrRegion r) -> r.bounds.y)
                .thenComparingInt(r -> r.bounds.x));
        for (QRCodeUtilForBoofcv.QrRegion region : ordered) {
            Rectangle bounds = expandAndClip(region.bounds, image.getWidth(), image.getHeight());
            String decoded = null;
            if (bounds.width > 0 && bounds.height > 0) {
                BufferedImage crop = copyCrop(image, bounds);
                decoded = decode(crop);
            }
            // BoofCV 已逐个定位并解出内容时，保留该结果作为单码解码器的兜底。
            if ((decoded == null || decoded.isEmpty()) && region.text != null && !region.text.isEmpty()) {
                decoded = region.text;
            }
            if (decoded != null && !decoded.isEmpty()) {
                results.add(decoded);
            }
        }
        return results;
    }

    /**
     * 多码画面的强力解码：对每个已定位的二维码区域分别运行完整识别链（BoofCV → ZXing → OpenCV）。
     * <p>
     * 与 {@link #decodeAll(BufferedImage)} 的区别：decodeAll 使用 BoofCV 的内置解码，
     * 本方法对每个区域都调用 decodeDetailed 进行完整引擎回退，成功率更高但耗时更久。
     * 主要用于缺页定向补采场景。
     * </p>
     * @param image 待解码的图像
     * @return 解码结果的文本列表（去重后返回）；无结果时返回空列表
     */
    public static List<String> decodeAllHeavy(BufferedImage image) {
        if (image == null) {
            return java.util.Collections.emptyList();
        }
        List<QRCodeUtilForBoofcv.QrRegion> regions = QRCodeUtilForBoofcv.findQrRegions(image);
        if (regions.size() <= 1) {
            Outcome outcome = decodeDetailed(image, true, true);
            if (outcome.text != null && !outcome.text.isEmpty()) {
                return java.util.Collections.singletonList(outcome.text);
            }
            if (!regions.isEmpty() && regions.get(0).text != null && !regions.get(0).text.isEmpty()) {
                return java.util.Collections.singletonList(regions.get(0).text);
            }
            return java.util.Collections.emptyList();
        }

        List<QRCodeUtilForBoofcv.QrRegion> ordered = new ArrayList<>(regions);
        ordered.sort(Comparator.comparingInt((QRCodeUtilForBoofcv.QrRegion r) -> r.bounds.y)
                .thenComparingInt(r -> r.bounds.x));
        List<String> results = new ArrayList<>(ordered.size());
        for (QRCodeUtilForBoofcv.QrRegion region : ordered) {
            Rectangle bounds = expandAndClip(region.bounds, image.getWidth(), image.getHeight());
            String decoded = null;
            if (bounds.width > 0 && bounds.height > 0) {
                decoded = decodeDetailed(copyCrop(image, bounds), true, true).text;
            }
            if ((decoded == null || decoded.isEmpty()) && region.text != null && !region.text.isEmpty()) {
                decoded = region.text;
            }
            if (decoded != null && !decoded.isEmpty() && !results.contains(decoded)) {
                results.add(decoded);
            }
        }
        return results;
    }

    /**
     * 四码画面回退解码：将 16:9 视频帧分成 4 个重叠象限，逐个运行单码解码器。
     * <p>
     * 重叠区域宽度为画宽/24（至少 8px），保护靠近分割线的二维码不被截断。
     * 结果去重基于完整 payload 字符串，而非简单 text 比较。
     * </p>
     * @param image 16:9 四码帧图像
     * @return 四个象限解码结果的并集（去重）；无结果时返回空列表
     */
    public static List<String> decodeFourQuadrants(BufferedImage image) {
        if (image == null) return java.util.Collections.emptyList();
        int midX = image.getWidth() / 2;
        int midY = image.getHeight() / 2;
        int marginX = Math.max(8, image.getWidth() / 24);
        int marginY = Math.max(8, image.getHeight() / 24);
        int[] xs = {0, Math.max(0, midX - marginX), 0, Math.max(0, midX - marginX)};
        int[] ys = {0, 0, Math.max(0, midY - marginY), Math.max(0, midY - marginY)};
        int[] x2s = {Math.min(image.getWidth(), midX + marginX), image.getWidth(),
                Math.min(image.getWidth(), midX + marginX), image.getWidth()};
        int[] y2s = {Math.min(image.getHeight(), midY + marginY), Math.min(image.getHeight(), midY + marginY),
                image.getHeight(), image.getHeight()};
        List<String> results = new ArrayList<>(4);
        for (int i = 0; i < 4; i++) {
            Rectangle bounds = new Rectangle(xs[i], ys[i], x2s[i] - xs[i], y2s[i] - ys[i]);
            String text = decode(copyCrop(image, bounds));
            if (text != null && !text.isEmpty() && !results.contains(text)) {
                results.add(text);
            }
        }
        return results;
    }

    /**
     * 裁剪并复制图像的指定区域。
     * 使用双三次插值和高质量渲染，避免二维码裁剪时产生锯齿或模糊。
     * @param source 源图像
     * @param bounds 要裁剪的矩形区域
     * @return 裁剪后的新 BufferedImage
     */
    private static BufferedImage copyCrop(BufferedImage source, Rectangle bounds) {
        // 保持原图的像素类型：灰度图保持灰度，彩色图转为BGR便于OpenCV引擎直接消费
        int type = source.getType() == BufferedImage.TYPE_BYTE_GRAY
                ? BufferedImage.TYPE_BYTE_GRAY : BufferedImage.TYPE_3BYTE_BGR;
        BufferedImage copy = new BufferedImage(bounds.width, bounds.height, type);
        Graphics2D graphics = copy.createGraphics();
        try {
            // 双三次插值：平滑缩放，减少二维码模块边缘锯齿
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            // 渲染质量优先：牺牲少量性能换取更高的图像质量
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            // 抗锯齿开启：消除裁剪边缘的锯齿效应
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.drawImage(source, 0, 0, bounds.width, bounds.height,
                    bounds.x, bounds.y, bounds.x + bounds.width, bounds.y + bounds.height, null);
        } finally {
            graphics.dispose();
        }
        return copy;
    }

    /**
     * 从文件路径解码二维码：先读取图像，再调用内存解码。
     * @param filePath 二维码图片的完整文件路径
     * @return 解码后的文本；读取失败或无二维码时返回 null
     * @throws IOException 文件读取异常时抛出
     */
    public static List<String> decodeAll(String filePath) throws IOException {
        BufferedImage image = ImageIO.read(new File(filePath));
        return decodeAll(image);
    }

    /**
     * 扩大并裁剪边界到图像范围内：为二维码检测区域添加边际余量。
     * 边际余量为区域最大边长的 4%（至少 8px），保护二维码安静区不被裁剪掉。
     * @param source 原始边界
     * @param width 图像宽度
     * @param height 图像高度
     * @return 扩大后的边界矩形
     */
    private static Rectangle expandAndClip(Rectangle source, int width, int height) {
        int margin = Math.max(8, (int) Math.ceil(Math.max(source.width, source.height) * 0.04));
        int x1 = Math.max(0, source.x - margin);
        int y1 = Math.max(0, source.y - margin);
        int x2 = Math.min(width, source.x + source.width + margin);
        int y2 = Math.min(height, source.y + source.height + margin);
        return new Rectangle(x1, y1, x2 - x1, y2 - y1);
    }

    /**
     * 从文件路径解析二维码：先读取图像，再调用内存解码。
     * 适用于单码图片文件（旧协议场景）。
     * @param filePath 二维码图片的完整文件路径
     * @return 解码后的文本；读取失败时返回 null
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
     * 从内存图像解析单个二维码：默认走完整识别链（stablePage=true）。
     * 识别顺序按实测耗时/成功率排：BoofCV(≈51ms, 80%) → ZXing(≈65ms, 49%) → OpenCV(≈249ms, 78%)。
     * 前两个引擎都是毫秒级，OpenCV 只在前两个都失败时才执行，避免每张废帧都跑最重的引擎。
     * @param image 待解码的内存图像
     * @return 解码后的文本；无结果时返回 null
     */
    public static String decode(BufferedImage image) {
        return decode(image, true);
    }

    /**
     * 从内存图像解析单个二维码，根据画面稳定性选择识别策略。
     * <p>
     * 视频里翻页过渡帧占了一半左右，这些帧跑完整识别链几乎都是失败，
     * 而 OpenCV 微信引擎单帧约 650ms、ZXing 约 200ms，代价很高。
     * 非稳定画面只用 BoofCV（约 65ms）快速试一次；
     * 稳定帧或"有码但未解出"的画面才走完整引擎链。
     * </p>
     * @param image 待解码的内存图像
     * @param stablePage 该画面是否为"停留稳定"的页（非翻页过渡帧）
     * @return 解码后的文本；无结果时返回 null
     */
    public static String decode(BufferedImage image, boolean stablePage) {
        return decodeDetailed(image, stablePage, false).text;
    }

    /**
     * 解码结果的数据载体：包含识别出的文本和 BoofCV 检测到的二维码区域数。
     * <p>
     * {@code detections > 0 && text == null} 说明画面中确实有二维码但轻量引擎没解出来，
     * 这种画面值得用更重的 OpenCV 引擎再试一次；{@code detections == 0} 的多是翻页过渡帧，
     * 重试没有意义。
     * </p>
     */
    public static class Outcome {
        /** 成功解码出的文本内容；为空表示该次解码失败 */
        public final String text;
        /** BoofCV 在画面中检测到的二维码区域数量 */
        public final int detections;

        Outcome(String text, int detections) {
            this.text = text;
            this.detections = detections;
        }
    }

    /**
     * 完整的三引擎解码链：BoofCV → ZXing → OpenCV，按画面稳定度和检测结果动态选择。
     * <p>
     * {@code stablePage=false} 且无二维码区域时：仅跑 BoofCV，直接返回（跳过 ZXing/OpenCV）。
     * {@code forceHeavy=true} 时：跳过所有短路判断，直接调用 OpenCV。
     * </p>
     * @param image 待解码的内存图像
     * @param stablePage 该画面是否为"停留稳定"的页
     * @param forceHeavy 是否强制使用最重的 OpenCV 引擎
     * @return 解码结果（文本 + 检测数）
     */
    public static Outcome decodeDetailed(BufferedImage image, boolean stablePage, boolean forceHeavy) {
        if (image == null) {
            return new Outcome(null, 0);
        }
        int detectionCount = 0;
        String res = null;
        try {
            QRCodeUtilForBoofcv.DetectResult detectResult = QRCodeUtilForBoofcv.detect(image);
            detectionCount = detectResult.detectionCount;
            res = detectResult.message;
            if (isValid(res)) {
                return new Outcome(res, detectionCount);
            }
        } catch (Exception e) {
            // 单个引擎异常不影响后续降级识别
            System.err.println("Boofcv解析二维码异常: " + e.getMessage());
        }
        // 画面里没有二维码特征，且不是停留页：判定为翻页过渡帧，直接放弃
        if (detectionCount <= 0 && !stablePage && !forceHeavy) {
            return new Outcome(null, detectionCount);
        }
        try {
            res = QRCodeUtilForZxing.decode(image);
            if (isValid(res)) {
                return new Outcome(res, detectionCount);
            }
        } catch (Exception e) {
            System.err.println("Zxing解析二维码异常: " + e.getMessage());
        }
        // OpenCV 微信引擎最重，只有确实检测到二维码区域（或被要求强制）时才值得调用
        if (detectionCount <= 0 && !forceHeavy) {
            return new Outcome(null, detectionCount);
        }
        if (openCvDecoderAvailable) {
            try {
                res = QRCodeUtilForOpencv.decode(image);
                if (isValid(res)) {
                    return new Outcome(res, detectionCount);
                }
            } catch (LinkageError e) {
                openCvDecoderAvailable = false;
                System.err.println("OpenCV 微信二维码引擎不可用，本次运行将跳过该引擎并继续使用 BoofCV/ZXing："
                        + e.getMessage());
            } catch (Exception e) {
                System.err.println("Opencv解析二维码异常: " + e.getMessage());
            }
        }
        return new Outcome(null, detectionCount);
    }

    private static boolean isValid(String res) {
        return res != null && res.length() >= MIN_VALID_LENGTH;
    }


    /**
     * 解析QRCode二维码
     *  先使用 Opencv 然后 Boofcv 然后Zxing
     * @param filePath  需要解析二维码图片完整地址
     */
    public static String decode1(String filePath ) throws IOException {
        String res = null;
        try {
            res = QRCodeUtilForOpencv.decode(filePath);
            if(res == null || res.length() < 20){
                System.err.println("Opencv解析二维码不符合预期，将使用Boofcv解析二维码" + filePath);
                res = QRCodeUtilForBoofcv.decode(filePath);
            }
            if(res == null || res.length() < 20){
                System.err.println("Boofcv解析二维码不符合预期，将使用Zxing解析二维码" + filePath);
                res = QRCodeUtilForZxing.decode(filePath);
            }
        }catch (Exception e){
            e.printStackTrace();
            try {
                System.err.println("解析二维码失败，将使用Boofcv解析二维码" + filePath);
                res = QRCodeUtilForBoofcv.decode(filePath);
                if(res == null || res.length() < 20){
                    System.err.println("Boofcv解析二维码不符合预期，将使用Zxing解析二维码" + filePath);
                    res = QRCodeUtilForZxing.decode(filePath);
                }
            }catch (Exception ee) {
                ee.printStackTrace();
                System.err.println("Boofcv解析二维码失败，将使用Zxing解析二维码" + filePath);
                try {
                    res = QRCodeUtilForZxing.decode(filePath);
                } catch (Exception ex) {
                    ex.printStackTrace();
                    System.err.println("Zxing解析二维码失败 " + filePath);
                }
            }
        }
        return  res;
    }


    public static void main(String[] args) throws Exception {
        //String filePath = "C:\\soft\\tesseract-ocr\\text\\temp_qr_codes/qr_code_35.png";
       // String filePath = "C:\\soft\\tesseract-ocr\\text\\ocr/69.png";
        String filePath = "C:\\soft\\二维码文件传输工具\\测试识别\\样票\\ffmpeg44.jpg";
        String decode = decode(filePath);
        System.out.println(decode);
    }

    public static void main1(String[] args) throws Exception {
        //String filePath = "C:\\soft\\tesseract-ocr\\text\\temp_qr_codes/qr_code_35.png";
        String filePath = "C:\\soft\\tesseract-ocr\\text\\ocr/66.jpg";

        String decode1 = QRCodeUtilForOpencv.decode(filePath);
        System.out.println("Opencv长度"+ decode1.length());
        String decode2 = QRCodeUtilForBoofcv.decode(filePath);
        System.out.println("Boofcv长度"+ decode2.length());
        String decode3 = QRCodeUtilForZxing.decode(filePath);
        System.out.println("Zxing长度"+ decode3.length());

        if(decode1.equals(decode2)  && decode1.equals(decode3) ){
            System.out.println("识别都一样");
        }else {
            System.err.println("识别不一样");
        }

        if(decode1.equals(decode2) ){
            System.out.println("Opencv 和 Boofcv 识别都一样");
        }else {
            System.err.println("Opencv 和 Boofcv 识别不一样");
        }


        if(decode1.equals(decode3) ){
            System.out.println("Opencv 和 Zxing 识别都一样");
        }else {
            System.err.println("Opencv 和 Zxing 识别不一样");
        }

        if(decode2.equals(decode3) ){
            System.out.println("Boofcv 和 Zxing 识别都一样");
        }else {
            System.err.println("Boofcv 和 Zxing 识别不一样");
        }

    }
}
