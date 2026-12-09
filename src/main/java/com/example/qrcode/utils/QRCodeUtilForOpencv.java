package com.example.qrcode.utils;


import org.bytedeco.javacpp.BytePointer;
import org.bytedeco.opencv.global.opencv_core;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.StringVector;
import org.bytedeco.opencv.opencv_wechat_qrcode.WeChatQRCode;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;


/**
 * 基于 OpenCV WeChatQRCode 模型的二维码解码工具类。
 * <p>
 * 使用微信开源的 WeChatQRCode 检测+识别一体化模型（基于 PaddlePaddle），
 * 对模糊/倾斜/低质量 QR 码有较高识别率（≈78%），但单帧耗时较长（≈249ms）。
 * 在识别链中作为兜底引擎，仅当前两个引擎（BoofCV、ZXing）都失败且确认画面
 * 中存在二维码区域时才被调用。
 * </p>
 * <p>
 * 关键设计：
 * <ul>
 *   <li>Engine 复用：ThreadLocal 持有 WeChatQRCode 实例，避免重复加载模型</li>
 *   <li>中文路径兼容：通过 ImageIO 读图，绕过 OpenCV imread 不支持中文路径的缺陷</li>
 *   <li>灰度图直传：TYPE_BYTE_GRAY 图像直接以单通道 Mat 喂给引擎，省去 6MB 彩色转换</li>
 *   <li>Native 内存管理：Mat 对象必须手动 close()，防止长视频识别时内存泄漏</li>
 * </ul>
 * </p>
 *
 * @see <a href="https://github.com/WeChatAI/WeChatOCR">WeChatOCR 开源项目</a>
 */
public class QRCodeUtilForOpencv {

    /**
     * 静态初始化块：预加载 OpenCV objdetect 模块。
     * <p>
     * WeChatQRCode 的原生库链接到 libopencv_objdetect。
     * 必须先加载 objdetect，JavaCPP 才能在加载 libjniopencv_wechat_qrcode 之前
     * 提取并加载 libopencv_objdetect（特别是在 macOS arm64 上）。
     * </p>
     */
    static {
        try {
            Class.forName("org.bytedeco.opencv.global.opencv_objdetect");
        } catch (ClassNotFoundException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    /**
     * 线程本地引擎持有者：WeChatQRCode 初始化需要加载 PaddlePaddle 模型，
     * 开销极大（约 600ms+），必须复用。
     * 使用 ThreadLocal 而非全局单例：既能并行识别，又避免多线程共享同一实例的线程安全问题。
     * 全局单例 + synchronized 会导致失败帧全部串行排队，实测反而成为最大瓶颈。
     */
    private static final ThreadLocal<WeChatQRCode> ENGINE_HOLDER =
            ThreadLocal.withInitial(WeChatQRCode::new);

    /** 获取当前线程的 WeChatQRCode 实例 */
    private static WeChatQRCode getWeChatQRCode() {
        return ENGINE_HOLDER.get();
    }

    /**
     * 从文件路径解析 QR 码。
     * <p>
     * 不能直接用 OpenCV 的 imread(filePath)，它不支持中文路径。
     * 本工具目录名常带中文（如「二维码文件传输工具」），会导致引擎静默失效。
     * 因此先用 ImageIO 读成内存图片再解码。
     * </p>
     * @param filePath 二维码图片的完整路径
     * @return 解码文本；文件读取失败返回 "0"
     * @throws IOException 文件读取异常时抛出
     */
    public static String decode(String filePath) throws IOException {
        BufferedImage image = ImageIO.read(new File(filePath));
        if (image == null) {
            return "0";
        }
        return decode(image);
    }

    /**
     * 从内存图像直接解码 QR 码（核心方法，避免落盘和中文路径问题）。
     * <p>
     * 根据图像类型选择处理路径：
     * <ul>
     *   <li>TYPE_BYTE_GRAY：直接以单通道 Mat 喂给引擎，省去 6MB 彩色转换</li>
     *   <li>其他类型：先转成 TYPE_3BYTE_BGR，便于直接拷贝到 3 通道 Mat</li>
     * </ul>
     * 每个 Mat 对象在 finally 块中手动 close()，防止 Native 内存泄漏。
     * </p>
     * @param image 待解码的内存图像
     * @return 解码文本；图像为 null 时返回 "0"
     */
    public static String decode(BufferedImage image) {
        if (image == null) {
            return "0";
        }
        // 灰度图直接按单通道 Mat 喂给引擎，省掉一次 6MB 级的彩色转换
        if (image.getType() == BufferedImage.TYPE_BYTE_GRAY) {
            Mat gray = new Mat(image.getHeight(), image.getWidth(), opencv_core.CV_8UC1);
            try {
                byte[] data = ((DataBufferByte) image.getRaster().getDataBuffer()).getData();
                gray.data().put(data, 0, data.length);
                return detectAndDecode(getWeChatQRCode(), gray);
            } finally {
                gray.close();
            }
        }
        BufferedImage bgrImage = image;
        // 转成 3通道BGR，便于直接拷贝到 Mat
        if (image.getType() != BufferedImage.TYPE_3BYTE_BGR) {
            bgrImage = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_3BYTE_BGR);
            Graphics2D g = bgrImage.createGraphics();
            try {
                g.drawImage(image, 0, 0, null);
            } finally {
                g.dispose();
            }
        }

        Mat mat = new Mat(bgrImage.getHeight(), bgrImage.getWidth(), opencv_core.CV_8UC3);
        try {
            byte[] data = ((DataBufferByte) bgrImage.getRaster().getDataBuffer()).getData();
            BytePointer ptr = mat.data();
            ptr.put(data, 0, data.length);

            return detectAndDecode(getWeChatQRCode(), mat);
        } finally {
            // 及时释放 native 内存，防止长视频识别时内存持续增长
            mat.close();
        }
    }

    /**
     * 调用 WeChatQRCode 引擎解码单帧图像。
     * <p>
     * Mat 参数可以是单通道灰度（CV_8UC1）或三通道 BGR（CV_8UC3）。
     * 返回的 StringVector 中，第一个元素为解码文本，后续元素为二维码四角坐标。
     * </p>
     * @param we  WeChatQRCode 引擎实例
     * @param mat 输入图像（单通道灰度或三通道BGR）
     * @return 解码出的文本内容；无结果时返回 "0"
     */
    private static String detectAndDecode(WeChatQRCode we, Mat mat) {
        // 微信二维码引擎解码，返回的valList中存放的是解码后的数据，points中Mat存放的是二维码4个角的坐标
        StringVector stringVector = we.detectAndDecode(mat);
        if (stringVector.empty()) {
            return "0";
        }
        // 取第一个解码结果，按 UTF-8 转为字符串
        String res = stringVector.get(0).getString(StandardCharsets.UTF_8);
        // 最后一位是'\u0000'，需要过滤掉
        if (res != null && res.length() > 2) {
            res = res.substring(0, res.length() - 1);
        }
        return res;
    }

    public static void main(String[] args) throws Exception {
        String filePath = "C:\\soft\\二维码文件传输工具\\测试识别\\样票\\增值税普票二维码.png";
        String decode =decode(filePath);

        System.out.println("解析结果=" + decode);

    }
}
