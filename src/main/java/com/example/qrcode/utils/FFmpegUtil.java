package com.example.qrcode.utils;



import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;

/**
 *
 *
 * 要将视频input.mp4分解成逐帧的PNG格式图片，并按照指定的命名格式保存在data目录下，可以使用以下FFmpeg命令：
 *
 * ffmpeg -i input.mp4 -vf "fps=1" data/%010d.png
 * 命令解释：
 *
 * -i input.mp4：指定输入文件。
 * -vf "fps=1"：视频过滤器，fps=1表示每秒提取一帧。如果要提取视频的每一帧，可以省略这个过滤器参数。
 * data/%010d.png：指定输出文件的路径和格式。data/是目标文件夹，%010d表示序列号将被格式化为十位数，前面用0填充。
 * 确保data目录已经存在，或者你可以在运行FFmpeg命令之前创建它，使用如下命令：
 *
 * mkdir -p data
 * 如果你想提取视频的每一帧，不限制于每秒一帧，可以使用以下命令：
 *
 * ffmpeg -i input.mp4 data/%010d.png
 * 这会将input.mp4中的每一帧都保存为PNG图片在data目录下，文件名从0000000000.png开始，依次递增。
 */
public class FFmpegUtil {
    // 保存合成图片以及视频文件夹
    private static final String TEMP_CONCATENATED_FILE_DIR = "/temp_concatenated/";

    // 视频按帧截图的图片名称前缀
    private static final String VIDEOTOPIC_NAME_PREFIX ="frame_";
    // 将4个图片合成一个 图片名称前缀
    private static final String CONCATENATEDIMAGE_NAME_PREFIX ="concatenated_";
    // 生成视频名称前缀
    // 生成视频需要将图片路径写入txt文本里面
    private static final String CONCATENATED_FILE_LIST_TXT_NAME ="concatenated_file_list.txt";

    // 将1个图片拆分4个 图片名称前缀
    private static final String SPILT_NAME_PREFIX ="split_";

    // 保存合成图片以及视频文件夹
    private static final String TEMP_SPILT_FILE_DIR = "/temp_split/";

    // 已不再使用：streamRawFrames 采用独立的流式管道，不需要这个线程池。
    // 保留以防外部依赖，但建议生产环境移除
    // @deprecated 不再使用
    static ExecutorService executorService = new ThreadPoolExecutor(100,200,60L, TimeUnit.SECONDS,new ArrayBlockingQueue<>(10000));


    private static volatile File tempFFmpeg;

    /**
     * 初始化FFmpeg
     * @return
     */
    private static  File  initFFmpeg() {
        // 将ffmpeg 直接放在Resources 下面，这样不需要本地安装了。
        // 从 JAR 中提取 ffmpeg.exe 到临时文件：由于 JAR 文件是只读的，无法直接从中执行可执行文件，因此需要先将 ffmpeg.exe 提取到一个临时文件中，然后再执行该文件

        String executable = isWindows() ? "ffmpeg.exe" : "ffmpeg";
        String configuredPath = System.getProperty("qrcode.ffmpeg.path");
        if (configuredPath != null && !configuredPath.trim().isEmpty()) {
            File configured = new File(configuredPath.trim());
            if (configured.isFile() && (isWindows() || configured.canExecute())) {
                return configured;
            }
            throw new IllegalStateException("FFmpeg 配置路径无效或不可执行：" + configuredPath);
        }
        File systemFFmpeg = findOnPath(executable);
        if (systemFFmpeg != null) {
            return systemFFmpeg;
        }
        if (!isWindows()) {
            String[] commonPaths = {"/opt/homebrew/bin/ffmpeg", "/usr/local/bin/ffmpeg", "/opt/local/bin/ffmpeg"};
            for (String path : commonPaths) {
                File candidate = new File(path);
                if (candidate.isFile() && candidate.canExecute()) {
                    return candidate;
                }
            }
        }
        String resourcePath = "/ffmpeg-8.0-essentials_build/bin/" + executable;
        File bundled = extractResourceToFile(resourcePath, executable);
        if (bundled != null && bundled.isFile()) {
            return bundled;
        }
        throw new IllegalStateException("未找到 FFmpeg。macOS 请安装 ffmpeg（例如 brew install ffmpeg）；Windows 请将 ffmpeg.exe 加入 PATH 或通过 -Dqrcode.ffmpeg.path 指定路径。");

    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private static File findOnPath(String command) {
        String path = System.getenv("PATH");
        if (path == null) {
            return null;
        }
        for (String directory : path.split(java.util.regex.Pattern.quote(File.pathSeparator))) {
            File candidate = new File(directory, command);
            if (candidate.isFile() && candidate.canExecute()) {
                return candidate;
            }
        }
        return null;
    }

    /**
     * 清理临时文件
     */
    public static  void  cleanFFmpeg() {
        // ffmpeg.exe 已改为固定目录缓存复用，退出时不再删除，下次启动可直接使用
        tempFFmpeg = null;
    }

    /**
     * 获取可执行的 ffmpeg 文件（首次调用时从资源中解压）
     */
    public static File getFFmpegFile() {
        if (tempFFmpeg == null) {
            tempFFmpeg = initFFmpeg();
        }
        return tempFFmpeg;
    }

    /**
     * 视频基本信息
     */
    public static class VideoInfo {
        /** 画面宽度 */
        public final int width;
        /** 画面高度 */
        public final int height;
        /** 总时长（秒） */
        public final double durationSeconds;
        /** 视频原生帧率，0 表示未解析到 */
        public final double fps;

        public VideoInfo(int width, int height, double durationSeconds) {
            this(width, height, durationSeconds, 0);
        }

        public VideoInfo(int width, int height, double durationSeconds, double fps) {
            this.width = width;
            this.height = height;
            this.durationSeconds = durationSeconds;
            this.fps = fps;
        }

        /**
         * 按指定采样帧率估算总帧数（用于进度和剩余时间估算）
         */
        public int estimateFrameCount(int fps) {
            return Math.max(1, (int) Math.round(durationSeconds * fps));
        }
    }

    /**
     * 读取视频分辨率、总时长（解析 ffmpeg -i 的输出）
     */
    public static VideoInfo probeVideo(String videoFilePath) throws IOException, InterruptedException {
        ProcessBuilder processBuilder = new ProcessBuilder(
                getFFmpegFile().getAbsolutePath(),
                "-hide_banner", "-i", videoFilePath);
        processBuilder.redirectErrorStream(true);
        Process process = processBuilder.start();

        StringBuilder output = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), "UTF-8"))) {
            String line;
            while ((line = reader.readLine()) != null) {
                output.append(line).append('\n');
            }
        } finally {
            process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS);
            process.destroy();
        }

        String text = output.toString();
        java.util.regex.Matcher durationMatcher =
                java.util.regex.Pattern.compile("Duration:\\s*(\\d+):(\\d+):(\\d+(?:\\.\\d+)?)").matcher(text);
        double duration = 0;
        if (durationMatcher.find()) {
            int h = Integer.parseInt(durationMatcher.group(1));
            int m = Integer.parseInt(durationMatcher.group(2));
            double s = Double.parseDouble(durationMatcher.group(3));
            duration = h * 3600 + m * 60 + s;
        }

        int width = 0;
        int height = 0;
        // 在 Video: 那一行里找 宽x高
        for (String line : text.split("\n")) {
            if (!line.contains("Video:")) {
                continue;
            }
            java.util.regex.Matcher sizeMatcher =
                    java.util.regex.Pattern.compile("(\\d{2,5})x(\\d{2,5})").matcher(line);
            if (sizeMatcher.find()) {
                width = Integer.parseInt(sizeMatcher.group(1));
                height = Integer.parseInt(sizeMatcher.group(2));
                break;
            }
        }
        if (width <= 0 || height <= 0 || duration <= 0) {
            throw new IOException("无法解析视频信息，可能不是支持的视频文件：" + videoFilePath);
        }
        // 原生帧率：采样帧率不能低于它，否则等于主动扔掉画面
        double fps = 0;
        java.util.regex.Matcher fpsMatcher =
                java.util.regex.Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*fps").matcher(text);
        if (fpsMatcher.find()) {
            try {
                fps = Double.parseDouble(fpsMatcher.group(1));
            } catch (NumberFormatException ignored) {
            }
        }
        System.out.println("视频信息：分辨率=" + width + "x" + height + " 时长=" + String.format("%.1f", duration)
                + "秒 帧率=" + (fps > 0 ? String.format("%.2f", fps) : "未知"));
        return new VideoInfo(width, height, duration, fps);
    }

    /**
     * 原始帧回调（8 位灰度数据，每帧 width*height 字节）
     *
     * 二维码识别只用亮度信息，所以直接让 ffmpeg 输出灰度：
     * 1080p 一帧 2MB 而不是 6MB，管道流量和内存拷贝都降到 1/3。
     */
    public interface RawFrameHandler {
        void onFrame(byte[] grayData, int width, int height, int frameIndex);
    }

    /**
     * 进度回调
     */
    public interface ProgressListener {
        void onProgress(int processedFrames, int totalFrames, long etaMillis);
    }

    /**
     * 流式读取参数
     */
    public static class RawFrameOptions {
        /** 采样帧率 */
        public final int fps;
        /** 起始时间（秒） */
        public double startSeconds = 0;
        /** 读取时长（秒），小于等于 0 表示读到结尾 */
        public double durationSeconds = -1;
        /** 输出最大宽度，0 表示保持原始分辨率；高度按比例缩放 */
        public int maxWidth = 0;
        /** 是否尝试 GPU 硬解（不支持时自动退回软件解码） */
        public boolean hardwareDecode = true;

        public RawFrameOptions(int fps) {
            this.fps = fps;
        }

        public RawFrameOptions from(double start, double duration) {
            this.startSeconds = start;
            this.durationSeconds = duration;
            return this;
        }

        public RawFrameOptions maxWidth(int width) {
            this.maxWidth = width;
            return this;
        }

        public RawFrameOptions hardwareDecode(boolean enabled) {
            this.hardwareDecode = enabled;
            return this;
        }
    }

    /**
     * GPU 硬解可用性缓存：按视频探测一次，避免每次读取都试
     */
    private static final java.util.Map<String, Boolean> HW_ACCEL_CACHE = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 丢弃子进程输出的 Java 8 写法。
     * ProcessBuilder.Redirect.DISCARD 是 Java 9 才有的常量，本项目编译级别是 8，
     * 直接用会报"找不到符号: 变量 DISCARD"，所以改成重定向到系统空设备。
     */
    private static ProcessBuilder.Redirect discard() {
        String os = System.getProperty("os.name", "");
        File nullDevice = new File(os.toLowerCase(java.util.Locale.ROOT).contains("win") ? "NUL" : "/dev/null");
        return ProcessBuilder.Redirect.to(nullDevice);
    }

    /**
     * 文件预检：检查视频文件是否有效（存在、可读、大小合理、可被 FFmpeg 探测）
     * 
     * @param videoFilePath 视频文件路径
     * @return 检测结果，success=true 表示通过
     * @throws IOException 文件无效时抛出详细说明
     */
    public static ValidationResult validateVideoFile(String videoFilePath) throws IOException {
        File file = new File(videoFilePath);
        
        // 1. 文件存在性检查
        if (!file.exists()) {
            return new ValidationResult(false, "文件不存在：" + videoFilePath);
        }
        
        // 2. 可读性检查
        if (!file.canRead()) {
            return new ValidationResult(false, "文件不可读，权限不足：" + videoFilePath);
        }
        
        // 3. 文件大小检查（小于 100KB 的可能是无效文件）
        long fileSize = file.length();
        if (fileSize < 100 * 1024) {
            return new ValidationResult(false, 
                "文件过小（" + formatFileSize(fileSize) + "），可能不是有效的视频文件");
        }
        
        // 4. 文件扩展名检查（仅警告，不阻断）
        String lowerName = file.getName().toLowerCase();
        boolean isVideoExt = lowerName.endsWith(".mp4") || lowerName.endsWith(".avi") || 
                             lowerName.endsWith(".mov") || lowerName.endsWith(".wmv") || 
                             lowerName.endsWith(".flv") || lowerName.endsWith(".webm");
        if (!isVideoExt) {
            return new ValidationResult(false, 
                "文件扩展名不典型（" + getFileExtension(file.getName()) + "），但将继续尝试处理");
        }
        
        // 5. FFmpeg 探测检查
        try {
            VideoInfo info = probeVideo(videoFilePath);
            if (info.width <= 0 || info.height <= 0 || info.durationSeconds <= 0) {
                return new ValidationResult(false, 
                    "FFmpeg 无法解析视频信息，可能不是有效的视频文件");
            }
            return new ValidationResult(true, 
                "文件有效：" + file.getName() + "（" + formatFileSize(fileSize) + "，" 
                + info.width + "x" + info.height + "，" 
                + String.format("%.1f", info.durationSeconds) + "秒）");
        } catch (Exception e) {
            return new ValidationResult(false, 
                "FFmpeg 探测失败：" + e.getMessage());
        }
    }
    
    /**
     * 文件验证结果
     */
    public static class ValidationResult {
        public final boolean success;
        public final String message;
        
        public ValidationResult(boolean success, String message) {
            this.success = success;
            this.message = message;
        }
        
        @Override
        public String toString() {
            return "ValidationResult{success=" + success + ", message=\"" + message + "\"}";
        }
    }
    
    /**
     * 格式化文件大小
     */
    public static String formatFileSize(long bytes) {
        if (bytes < 1024) return bytes + "B";
        if (bytes < 1024 * 1024) return String.format("%.1fKB", bytes / 1024.0);
        if (bytes < 1024 * 1024 * 1024) return String.format("%.1fMB", bytes / (1024.0 * 1024));
        return String.format("%.1fGB", bytes / (1024.0 * 1024 * 1024));
    }
    
    /**
     * 获取文件扩展名
     */
    public static String getFileExtension(String fileName) {
        int lastDot = fileName.lastIndexOf('.');
        return lastDot >= 0 ? fileName.substring(lastDot + 1) : "无扩展名";
    }

    /**
     * 探测 GPU 硬解是否可用（d3d11va 会把解码放到显卡上，HEVC 10bit 1080p 实测快 1.7 倍）
     */
    private static boolean isHardwareDecodeUsable(String videoFilePath) {
        Boolean cached = HW_ACCEL_CACHE.get(videoFilePath);
        if (cached != null) {
            return cached;
        }
        boolean usable = false;
        if (!isWindows()) {
            HW_ACCEL_CACHE.put(videoFilePath, Boolean.FALSE);
            return false;
        }
        Process process = null;
        try {
            ProcessBuilder pb = new ProcessBuilder(
                    getFFmpegFile().getAbsolutePath(),
                    "-hide_banner", "-loglevel", "error", "-nostdin",
                    "-hwaccel", "d3d11va",
                    "-i", videoFilePath,
                    "-t", "1",
                    "-f", "null", "-");
            pb.redirectError(discard());
            pb.redirectOutput(discard());
            process = pb.start();
            usable = process.waitFor(30, java.util.concurrent.TimeUnit.SECONDS) && process.exitValue() == 0;
        } catch (Exception e) {
            usable = false;
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
        System.out.println("GPU 硬解（d3d11va）" + (usable ? "可用，将使用硬件解码" : "不可用，改用软件解码"));
        HW_ACCEL_CACHE.put(videoFilePath, usable);
        return usable;
    }

    /**
     * 流式读取视频帧：由 ffmpeg 直接输出裸灰度数据到管道，不再落盘生成图片。
     * 相比"先抽成几千张 PNG 再读回来识别"，省掉了 PNG 编码、写盘、读盘、解码的全部开销。
     *
     * @param handler  帧回调（数据缓冲区会被复用，回调里如需保留必须自行拷贝）
     * @param listener 进度回调，可为 null
     * @return 实际读取到的帧数
     */
    public static int streamRawFrames(String videoFilePath, VideoInfo info, RawFrameOptions options,
                                      RawFrameHandler handler, ProgressListener listener)
            throws IOException, InterruptedException {
        boolean hw = options.hardwareDecode && isHardwareDecodeUsable(videoFilePath);
        int frames = streamRawFrames(videoFilePath, info, options, hw, handler, listener);
        if (frames == 0 && hw) {
            // 硬解中途失败（驱动/显存问题）时退回软件解码再试一次
            System.out.println("GPU 硬解读取失败，退回软件解码重试");
            HW_ACCEL_CACHE.put(videoFilePath, Boolean.FALSE);
            frames = streamRawFrames(videoFilePath, info, options, false, handler, listener);
        }
        return frames;
    }

    private static int streamRawFrames(String videoFilePath, VideoInfo info, RawFrameOptions options,
                                       boolean hardwareDecode,
                                       RawFrameHandler handler, ProgressListener listener)
            throws IOException, InterruptedException {

        int fps = options.fps;
        double startSeconds = options.startSeconds;
        double durationSeconds = options.durationSeconds;

        // 输出分辨率：限制最大宽度，高度按比例并保证偶数（H.264/HEVC 要求偶数尺寸）
        int outWidth = info.width;
        int outHeight = info.height;
        if (options.maxWidth > 0 && info.width > options.maxWidth) {
            outWidth = options.maxWidth % 2 == 0 ? options.maxWidth : options.maxWidth - 1;
            outHeight = (int) Math.round(info.height * (outWidth / (double) info.width));
            if (outHeight % 2 != 0) {
                outHeight--;
            }
        }

        double window = (durationSeconds > 0) ? durationSeconds : Math.max(0, info.durationSeconds - startSeconds);
        int totalFrames = Math.max(1, (int) Math.round(window * fps));

        StringBuilder filters = new StringBuilder("fps=").append(fps);
        if (outWidth != info.width) {
            // 识别只需要二维码模块清晰；缩到 1152 宽后 Boofcv 检测快 5 倍以上，成功率不降
            // （实测 1080p：原始 97ms/帧 → 1152 宽 17ms/帧）
            filters.append(",scale=").append(outWidth).append(':').append(outHeight)
                   .append(":flags=bilinear");
        }

        java.util.List<String> cmd = new java.util.ArrayList<>();
        cmd.add(getFFmpegFile().getAbsolutePath());
        cmd.add("-hide_banner");
        cmd.add("-loglevel");
        cmd.add("error");
        cmd.add("-nostdin");
        if (hardwareDecode) {
            cmd.add("-hwaccel");
            cmd.add("d3d11va");
        }
        if (startSeconds > 0) {
            // 输入侧 seek：先跳到最近的关键帧再解码丢弃，速度快且输出时间点准确
            cmd.add("-ss");
            cmd.add(String.format(java.util.Locale.ROOT, "%.3f", startSeconds));
        }
        if (durationSeconds > 0) {
            cmd.add("-t");
            cmd.add(String.format(java.util.Locale.ROOT, "%.3f", durationSeconds));
        }
        cmd.add("-i");
        cmd.add(videoFilePath);
        cmd.add("-vf");
        cmd.add(filters.toString());
        cmd.add("-f");
        cmd.add("rawvideo");
        cmd.add("-pix_fmt");
        cmd.add("gray");
        cmd.add("-");

        int frameSize = outWidth * outHeight;
        int w = outWidth;
        int h = outHeight;

        ProcessBuilder processBuilder = new ProcessBuilder(cmd);
        processBuilder.redirectError(discard());
        Process process = processBuilder.start();

        long startTime = System.currentTimeMillis();
        int frameIndex = 0;
        byte[] buffer = new byte[frameSize];
        // 注意：Windows 管道上大块读取反而极慢（实测 4MB 缓冲只有 19MB/s，64KB 能到 300MB/s+），
        // 所以这里用小块循环读满一帧
        try (InputStream in = process.getInputStream()) {
            while (true) {
                int read = readFully(in, buffer);
                if (read < frameSize) {
                    break;
                }
                handler.onFrame(buffer, w, h, frameIndex);
                frameIndex++;

                if (listener != null && (frameIndex % 5 == 0 || frameIndex == totalFrames)) {
                    long elapsed = System.currentTimeMillis() - startTime;
                    long eta = 0;
                    if (frameIndex > 0 && frameIndex < totalFrames) {
                        eta = elapsed * (totalFrames - frameIndex) / frameIndex;
                    }
                    listener.onProgress(frameIndex, totalFrames, eta);
                }
            }
        } catch (IOException e) {
            // 管道中断时的日志（正常情况：视频播放完毕）
            if (frameIndex > 0) {
                // 正常读完
            } else {
                throw new IOException("FFmpeg 管道读取失败，视频可能无法播放：" + videoFilePath, e);
            }
        } finally {
            process.destroy();
            process.waitFor(15, java.util.concurrent.TimeUnit.SECONDS);
        }
        return frameIndex;
    }

    /**
     * 读满一个缓冲区的数据（管道可能分多次返回）
     * 单次读取限制在 64KB：Windows 管道大块读会严重掉速
     */
    private static int readFully(InputStream in, byte[] buffer) throws IOException {
        int offset = 0;
        final int maxChunk = 64 * 1024;
        while (offset < buffer.length) {
            int read = in.read(buffer, offset, Math.min(maxChunk, buffer.length - offset));
            if (read < 0) {
                break;
            }
            offset += read;
        }
        return offset;
    }




    /**
     * 将视频按照一帧一帧的输出成图片
     // 如果视频的帧率为 24 FPS，那么一帧的时间是 1/24≈0.0417 秒。
     // 如果视频的帧率为 30 FPS，那么一帧的时间是 1/30≈0.0333 秒。
     // 如果视频的帧率为 60 FPS，那么一帧的时间是 1/60≈0.0167 秒。
     * @param videoFilePath  视频文件路径
     * @param outputDirPath  按帧输出图片目录
     */
    public static void videoToPic(String videoFilePath, String outputDirPath) {

        System.out.println("视频文件路径" + videoFilePath );
        // 检查目录 并清理一下 按帧输出图片目录路径里面 旧文件
        FilesUtil.checkAndClear(outputDirPath,VIDEOTOPIC_NAME_PREFIX);

        try {
            if (tempFFmpeg == null) {
                tempFFmpeg = initFFmpeg();
            }
            // 构建FFmpeg命令
            // -hide_banner -loglevel error：减少控制台输出，逐行打印FFmpeg日志本身也有不小的开销
            // fps=15：每秒提取15帧
            ProcessBuilder processBuilder = new ProcessBuilder(
                    tempFFmpeg.getAbsolutePath(),
                    "-hide_banner", "-loglevel", "error",
                    "-i", videoFilePath,
                    "-vf", "fps=15",  // 每秒提取15帧
                    outputDirPath + "frame_%04d.png"
            );
            Process process = processBuilder.start();

            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getErrorStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    System.out.println(line);  // 打印FFmpeg输出信息
                }
            }

            boolean completed = process.waitFor(300, java.util.concurrent.TimeUnit.SECONDS);
            if (!completed) {
                System.err.println("FFmpeg 处理超时，强制终止");
                process.destroyForcibly();
            } else {
                System.out.println("FFmpeg exited with code: " + process.exitValue());
            }

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            System.err.println("FFmpeg 处理被中断");
        } catch (IOException e) {
            System.err.println("FFmpeg 执行失败：" + e.getMessage());
        }
    }

    /**
     *  将resource 文件复制到临时文件夹里面
     * @param resourcePath
     * @return
     */
    private static File extractResourceToFile(String resourcePath, String executableName) {
        try (InputStream inputStream = FFmpegUtil.class.getResourceAsStream(resourcePath)) {
            if (inputStream == null) {
                System.err.println("Resource not found: " + resourcePath);
                return null;
            }

            // 缓存到固定目录复用：FFmpeg 二进制文件较大，每次启动都从 jar 解压要花 20 秒
            Path cacheDir = java.nio.file.Paths.get(System.getProperty("java.io.tmpdir"), "qrcode-forwin");
            Files.createDirectories(cacheDir);
            Path cacheFile = cacheDir.resolve(executableName);
            long resourceSize = inputStream.available();
            if (Files.exists(cacheFile) && Files.size(cacheFile) > 1024 * 1024
                    && (resourceSize <= 0 || Files.size(cacheFile) >= resourceSize * 0.95)) {
                File cached = cacheFile.toFile();
                cached.setExecutable(true);
                return cached;
            }

            Path tempFilePath = cacheFile;
            Files.copy(inputStream, tempFilePath, StandardCopyOption.REPLACE_EXISTING);
            File tempFile = tempFilePath.toFile();

            // 设置文件权限为可执行
            if (!tempFile.setExecutable(true)) {
                System.err.println("Failed to set executable permission for: " + tempFile.getAbsolutePath());
            }

            return tempFile;
        } catch (IOException e) {
            e.printStackTrace();
            return null;
        }
    }




    /**
     * 将4个二维码拼接成一个图片 然后分别在4个拐角
     */
    public static void concatenatedImage(String imagePath1,
                                         String imagePath2,
                                         String imagePath3,
                                         String imagePath4,
                                         String outImagePath) {
        System.out.println("合成图片文件路径" + outImagePath );


        try {
            if (tempFFmpeg == null) {
                tempFFmpeg = initFFmpeg();
            }
            // 构建FFmpeg命令
            String[] command = {
                    tempFFmpeg.getAbsolutePath(),
                    "-f", "lavfi",
                    "-i", "color=c=black:s=1980x1280:d=1:r=1",
                    "-i", imagePath1,
                    "-i", imagePath2,
                    "-i", imagePath3,
                    "-i", imagePath4,
                    "-filter_complex", "[0:v][1:v]overlay=shortest=1:x=0:y=0[top_left_overlay];[top_left_overlay][2:v]overlay=shortest=1:x=1480:y=0[top_right_overlay];[top_right_overlay][3:v]overlay=shortest=1:x=0:y=780[bottom_left_overlay];[bottom_left_overlay][4:v]overlay=shortest=1:x=1480:y=780",
                    outImagePath
            };

            System.out.println("合成图片FFmpeg命令 =ffmpeg " + String.join(" ", command));
            ProcessBuilder processBuilder = new ProcessBuilder(command);
            Process process = processBuilder.start();

            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getErrorStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    System.out.println(line);  // 打印FFmpeg输出信息
                }
            }

            boolean completed = process.waitFor(60, java.util.concurrent.TimeUnit.SECONDS);
            if (!completed) {
                System.err.println("FFmpeg 合成图片超时，强制终止");
                process.destroyForcibly();
            } else {
                int exitCode = process.exitValue();
                System.out.println("合成图片FFmpeg exited with code: " + exitCode);
                System.out.println(" 将4个二维码拼接成一个图片成功 " + outImagePath);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            System.err.println("FFmpeg 合成图片被中断");
        } catch (IOException e) {
            System.err.println("FFmpeg 合成图片失败：" + e.getMessage());
        }
    }

    /**
     * 将一个图片拆分成4个图片
     */
    public static String splitImage( String inImageDir){
        System.out.println("开始拆分图片   原图片文件夹路径 " + inImageDir);

        // 获取 Path 对象
        Path pathToFile = Paths.get(inImageDir);
        // 获取父父路径
        Path parentPath = pathToFile.getParent();
        String splitImageDirPath = parentPath +TEMP_SPILT_FILE_DIR;
        System.out.println("开始拆分图片    " + splitImageDirPath);
        // 检查目录 并清理一下  旧文件
        FilesUtil.checkAndClear(splitImageDirPath,SPILT_NAME_PREFIX);

        File directory = new File(inImageDir);
        File[] files = directory.listFiles();
        // 遍历文件夹 得到要处理的图片路径
        List<String> todoSplitImageList = new ArrayList<>();
        for (File file : files) {
            if(file.isFile() &&
                    (file.getPath().endsWith("png")
                            ||file.getPath().endsWith("PNG")
                            ||file.getPath().endsWith("jpg")
                            ||file.getPath().endsWith("JPG")
                    )){
                File absoluteFile = file.getAbsoluteFile();
                todoSplitImageList.add(absoluteFile.getPath());
            }
        }
        // 使用多线程处理
        // 分批处理（当待处理突破集合大于线程池最大队列容量之后会报RejectedExecutionException）
        int batchSize = 1000; // 每次提交的任务数量


        int page = 1;
        for (int i = 0; i < todoSplitImageList.size(); i += batchSize) {
            int end = Math.min(i + batchSize, todoSplitImageList.size());
            List<String> batch = todoSplitImageList.subList(i, end);
            CountDownLatch countDownLatch = new CountDownLatch(batch.size());
            for (int j = 0; j < batch.size(); j++) {
                //图片合并
                // 页码从0开始
                String pageString1 = String.format("%05d",page++);
                String splitImageName1 =   splitImageDirPath + SPILT_NAME_PREFIX + pageString1 + ".png";

                String pageString2 = String.format("%05d",page++);
                String splitImageName2 =   splitImageDirPath + SPILT_NAME_PREFIX + pageString2 + ".png";

                String pageString3 = String.format("%05d",page++);
                String splitImageName3 =   splitImageDirPath + SPILT_NAME_PREFIX + pageString3 + ".png";

                String pageString4 = String.format("%05d",page++);
                String splitImageName4 =   splitImageDirPath + SPILT_NAME_PREFIX + pageString4 + ".png";

                String inImagePath = batch.get(j);
                executorService.execute(()->{
                    try {
                        splitImage(inImagePath, splitImageName1, splitImageName2, splitImageName3,splitImageName4); ;
                    } catch (Exception e) {
                        System.out.println("使用多线程处理异常"+e.toString());
                        e.printStackTrace();
                    }finally {
                        // 计数器加一
                        countDownLatch.countDown();
                    }

                });
            }
            // 等待所有线程处理完成
            try {
                countDownLatch.await();
            }catch (Exception e){
                System.out.println("使用多线程处理超时异常"+e.toString());
            }
        }


        return splitImageDirPath;

    }


    /**
     * 将一个图片拆分成4个图片
     */
    public static void splitImage( String inImagePath,
                                   String spltImagePath1,
                                   String spltImagePath2,
                                   String spltImagePath3,
                                   String spltImagePath4) {
        System.out.println("拆分图片文件路径" + inImagePath );


        try {
            if (tempFFmpeg == null) {
                tempFFmpeg = initFFmpeg();
            }
            // 计算图片分辨率

            BufferedImage image = ImageIO.read(new File(inImagePath));
            if (image == null) {
                System.err.println("无法读取图片，可能不是有效图片文件：" + inImagePath);
                return;
            }
            int width = image.getWidth();
            int height = image.getHeight();

            System.out.println("图片宽度"+ width + "图片高度"+ height );
            // 需要裁剪的图片大小是
            int newWidth =width/2;
            int newHeight = height/2;
            String format =String.format("[0:v]crop=w=%d:h=%d:x=0:y=0[top_left];" + //上左 x=0:y=0
                            "[0:v]crop=w=%d:h=%d:x=%d:y=0[top_right];" +               //上右 x=宽度/2:y=0
                            "[0:v]crop=w=%d:h=%d:x=0:y=%d[bottom_left];" +              //下左 x=0:y=高度/2
                            "[0:v]crop=w=%d:h=%d:x=%d:y=%d[bottom_right]" ,           //下右 x=宽度/2:y=高度/2
                    newWidth,newHeight,
                    newWidth,newHeight,newWidth,
                    newWidth,newHeight,newHeight,
                    newWidth,newHeight,newWidth,newHeight
            ) ;
            // 构建FFmpeg命令
            //ffmpeg -i 1111.jpg -filter_complex "[0:v]crop=w=1000:h=600:x=0:y=0[top_left];[0:v]crop=w=1000:h=600:x=1480:y=0[top_right];[0:v]crop=w=1000:h=600:x=0:y=780[bottom_left];[0:v]crop=w=1000:h=600:x=1480:y=780[bottom_right]" -map "[top_left]" top_left_output.jpg -map "[top_right]" top_right_output.jpg -map "[bottom_left]" bottom_left_output.jpg -map "[bottom_right]" bottom_right_output.jpg
            String[] command = {
                    tempFFmpeg.getAbsolutePath(),
                    "-i", inImagePath,
                    "-filter_complex", format,
                    "-map", "[top_left]", spltImagePath1,
                    "-map", "[top_right]", spltImagePath2,
                    "-map", "[bottom_left]", spltImagePath3,
                    "-map", "[bottom_right]", spltImagePath4
            };

            System.out.println("拆分图片FFmpeg命令 =ffmpeg " + String.join(" ", command));

            ProcessBuilder processBuilder = new ProcessBuilder(command);


            Process process = processBuilder.start();

            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getErrorStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    System.out.println(line);  // 打印FFmpeg输出信息
                }
            }

            boolean completed = process.waitFor(60, java.util.concurrent.TimeUnit.SECONDS);
            if (!completed) {
                System.err.println("FFmpeg 拆分图片超时，强制终止");
                process.destroyForcibly();
            } else {
                int exitCode = process.exitValue();
                System.out.println("拆分图片 FFmpeg exited with code: " + exitCode);
            }

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            System.err.println("FFmpeg 拆分图片被中断");
        } catch (IOException e) {
            System.err.println("FFmpeg 拆分图片失败：" + e.getMessage());
        }
    }

    /**
     * 根据图片文件夹生成视频
     */
    public static String geneteVideoFromImageDir(String concatenatedImageDirPath) throws IOException, InterruptedException {
        return geneteVideoFromImageDir(concatenatedImageDirPath, 3);
    }

    /** Generate an MP4 with one source image per frame at the requested frame rate. */
    public static String geneteVideoFromImageDir(String concatenatedImageDirPath, int framesPerSecond)
            throws IOException, InterruptedException {
        return geneteVideoFromImageDir(concatenatedImageDirPath, (double) framesPerSecond);
    }

    public static String geneteVideoFromImageDir(String concatenatedImageDirPath, double framesPerSecond)
            throws IOException, InterruptedException {
        return geneteVideoFromImageDir(concatenatedImageDirPath, framesPerSecond, "video");
    }

    public static String geneteVideoFromImageDir(String concatenatedImageDirPath, double framesPerSecond,
                                                  String fileNamePrefix)
            throws IOException, InterruptedException {
        if (Double.isNaN(framesPerSecond) || Double.isInfinite(framesPerSecond)
                || framesPerSecond < 0.1 || framesPerSecond > 30) {
            throw new IllegalArgumentException("视频帧率需在 0.1 到 30 fps 之间。");
        }
        System.out.println("根据图片文件夹生成视频文件路径" + concatenatedImageDirPath );
        try {
            Path imageDirectory = Paths.get(concatenatedImageDirPath).toAbsolutePath();
            Files.createDirectories(imageDirectory);
            if (tempFFmpeg == null) {
                tempFFmpeg = initFFmpeg();
            }
            //  读取图片列表并生成txt
            String outputFile = imageDirectory.resolve(CONCATENATED_FILE_LIST_TXT_NAME).toString();

            // 获取文件夹中的所有 PNG 图片文件
            List<File> imageFiles = FilesUtil.getImageFiles(concatenatedImageDirPath);
            if (imageFiles.isEmpty()) {
                throw new IOException("二维码目录中没有 PNG 图片：" + concatenatedImageDirPath);
            }
            // 数字自然序，避免 qr_code_10.png 排在 qr_code_2.png 前面。
            imageFiles.sort(FFmpegUtil::compareNaturalFileNames);
            // 写入 concatenated_file_list.txt
            // 注意：开头把第一张图多重复两次（约1秒），给"录制开始偏晚"留出余量，
            // 否则第0页（文件头所在页）一旦没录到，整个文件都无法还原
            try (BufferedWriter writer = new BufferedWriter(new FileWriter(outputFile))) {
                if (!imageFiles.isEmpty()) {
                    File first = imageFiles.get(0);
                    for (int i = 0; i < 2; i++) {
                        writer.write("file '" + first.getAbsolutePath().replace("\\", "\\\\") + "'");
                        writer.newLine();
                    }
                }
                for (File file : imageFiles) {
                    writer.write("file '" + file.getAbsolutePath().replace("\\", "\\\\") + "'");
                    writer.newLine();
                }
                System.out.println("生成 concatenated_file_list.txt  成功.");
            } catch (IOException e) {
                throw new IOException("写入 FFmpeg 图片清单失败：" + outputFile, e);
            }


            String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss_SSS").format(new Date());
            String safePrefix = sanitizeFileNamePrefix(fileNamePrefix);
            String videoPath = imageDirectory.resolve(safePrefix + "_" + timestamp + ".mp4").toString();
            // 定义FFmpeg命令
            String[] command = {
                    tempFFmpeg.getAbsolutePath(),
                    "-y",
                    "-r", String.format(Locale.ROOT, "%.3f", framesPerSecond),
                    "-f", "concat",
                    "-safe", "0", //-f concat 和 -safe 0 选项来读取文件列表
                    "-i", outputFile,
                    "-c:v", "libx264",//使用H.264编码器。
                    "-pix_fmt", "yuv420p",videoPath//-pix_fmt yuv420p: 设置像素格式为yuv420p。
            };

            System.out.println("根据图片文件夹生成视频FFmpeg命令 =ffmpeg " + String.join(" ", command));
            ProcessBuilder processBuilder = new ProcessBuilder(command);
            Process process = processBuilder.start();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getErrorStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    System.out.println(line);
                }
            }
            boolean completed = process.waitFor(600, java.util.concurrent.TimeUnit.SECONDS);
            if (!completed) {
                System.err.println("FFmpeg 生成视频超时，强制终止");
                process.destroyForcibly();
                throw new IOException("FFmpeg 生成视频超时：" + videoPath);
            }
            int exitCode = process.exitValue();
            System.out.println("生成视频文件 FFmpeg exited with code: " + exitCode);
            if (exitCode != 0 || !new File(videoPath).isFile() || new File(videoPath).length() == 0) {
                throw new IOException("FFmpeg 生成视频失败（退出码 " + exitCode + "）：" + videoPath);
            }
            System.out.println("根据图片文件夹生成视频文件完成 " + videoPath);
            return videoPath;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw e;
        }
    }

    private static String sanitizeFileNamePrefix(String value) {
        if (value == null || value.trim().isEmpty()) return "video";
        String safe = value.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        return safe.isEmpty() || ".".equals(safe) || "..".equals(safe) ? "video" : safe;
    }

    private static int compareNaturalFileNames(File left, File right) {
        java.util.regex.Pattern pattern = java.util.regex.Pattern.compile("^(.*?)(\\d+)(\\.[^.]+)$");
        java.util.regex.Matcher a = pattern.matcher(left.getName());
        java.util.regex.Matcher b = pattern.matcher(right.getName());
        if (a.matches() && b.matches() && a.group(1).equalsIgnoreCase(b.group(1))
                && a.group(3).equalsIgnoreCase(b.group(3))) {
            int byNumber = Long.compare(Long.parseLong(a.group(2)), Long.parseLong(b.group(2)));
            if (byNumber != 0) {
                return byNumber;
            }
        }
        return left.getName().compareToIgnoreCase(right.getName());
    }



    /**
     * 将生成二维码文件夹 里面的图片全成 一个图片4个二维码，然后生成1秒张的视频
     *  跟图片的文件夹同一级 生成 /temp_concatenated/ 文件夹保存 合成图片和视频
     * @param qrcodeFilePath 生成二维码文件夹
     * @return  qrcodeFilePath 合成图片和视频文件夹路径
     */
    public static  String  geneteConcatenatedImageAndVideo(String qrcodeFilePath ) throws IOException, InterruptedException {

        System.out.println("开始解析图片二维码合成和生成视频  原图片路径 " + qrcodeFilePath);
        // 获取 Path 对象
        Path pathToFile = Paths.get(qrcodeFilePath);
        // 获取父父路径
        Path parentPath = pathToFile.getParent();
        String concatenatedImageDirPath = parentPath +TEMP_CONCATENATED_FILE_DIR;
        System.out.println("开始解析图片二维码合成和生成视频  合成图片以及视频路径 " + concatenatedImageDirPath);


        // 检查目录 并清理一下  旧文件
        FilesUtil.checkAndClear(concatenatedImageDirPath,CONCATENATEDIMAGE_NAME_PREFIX);

        File directory = new File(qrcodeFilePath);
        File[] files = directory.listFiles();
        // 遍历文件夹 得到要处理的图片路径
        List<String> todoConcatenatedImageList = new ArrayList<>();
        for (File file : files) {
            if(file.isFile() &&
                    (file.getPath().endsWith("png")
                            ||file.getPath().endsWith("PNG")
                            ||file.getPath().endsWith("jpg")
                            ||file.getPath().endsWith("JPG")
                    )){
                File absoluteFile = file.getAbsoluteFile();
                todoConcatenatedImageList.add(absoluteFile.getPath());
            }
        }
        // 使用多线程处理
        // 分批处理（当待处理突破集合大于线程池最大队列容量之后会报RejectedExecutionException）
        int batchSize = 4; // 每次提交的任务数量
        CountDownLatch countDownLatch = new CountDownLatch( (todoConcatenatedImageList.size() + batchSize - 1) / batchSize);

        int page = 1;
        for (int i = 0; i < todoConcatenatedImageList.size(); i += batchSize) {
            int end = Math.min(i + batchSize, todoConcatenatedImageList.size());
            List<String> batch = todoConcatenatedImageList.subList(i, end);

            String imagePath1 = null;
            String imagePath2 = null;
            String imagePath3 = null;
            String imagePath4 = null;
            for (int j = 0; j < batch.size(); j++) {
                if(j==0){
                    imagePath1 = batch.get(0);
                }
                if(j==1){
                    imagePath2 = batch.get(1);
                }
                if(j==2){
                    imagePath3 = batch.get(2);
                }
                if(j==3){
                    imagePath4 = batch.get(3);
                }
                // 如果有不足4张，其他位置图片默认跟第一张一样
                if(imagePath2 == null){
                    imagePath2 = imagePath1;
                }
                if(imagePath3 == null){
                    imagePath3 = imagePath1;
                }
                if(imagePath4 == null){
                    imagePath4 = imagePath1;
                }
            }
            //图片合并
            // 页码从0开始
            String pageString = String.format("%05d",page++);
            String concatenatedImageName =   concatenatedImageDirPath + CONCATENATEDIMAGE_NAME_PREFIX + pageString + ".png";

            String finalImagePath = imagePath1;
            String finalImagePath1 = imagePath2;
            String finalImagePath2 = imagePath3;
            String finalImagePath3 = imagePath4;
            executorService.execute(()->{
                try {
                    concatenatedImage(finalImagePath, finalImagePath1, finalImagePath2, finalImagePath3,concatenatedImageName) ;
                } catch (Exception e) {
                    System.out.println("使用多线程处理异常"+e.toString());
                    e.printStackTrace();
                }finally {
                    // 计数器加一
                    countDownLatch.countDown();
                }

            });
        }
        // 等待所有线程处理完成
        try {
            countDownLatch.await();
        }catch (Exception e){
            System.out.println("使用多线程处理超时异常"+e.toString());
        }
        // 将图片合成视频
        geneteVideoFromImageDir(concatenatedImageDirPath);
        return concatenatedImageDirPath;
    }








    public static void main(String[] args) {
        String qrcodeFilePath =  "C:\\soft\\二维码文件传输工具\\测试1\\temp_concatenated";
        // 将生成二维码文件夹 里面的图片全成 一个图片4个二维码，然后生成1秒张的视频
        splitImage( qrcodeFilePath );
        cleanFFmpeg();
    }

    public static void main4(String[] args) throws IOException, InterruptedException {
        String qrcodeFilePath =  "C:\\soft\\二维码文件传输工具\\测试\\合并测试\\in\\";
        // 将生成二维码文件夹 里面的图片全成 一个图片4个二维码，然后生成1秒张的视频
        geneteConcatenatedImageAndVideo( qrcodeFilePath );
        cleanFFmpeg();
    }



    public static void main3(String[] args) {
        //图片拆分
        String inImagePath ="C:\\soft\\二维码文件传输工具\\测试\\111\\1111.jpg";
        String spltImagePath1 ="C:\\soft\\二维码文件传输工具\\测试\\111\\spltImagePath1.png";
        String spltImagePath2 ="C:\\soft\\二维码文件传输工具\\测试\\111\\spltImagePath2.png";
        String spltImagePath3 ="C:\\soft\\二维码文件传输工具\\测试\\111\\spltImagePath3.png";
        String spltImagePath4 = "C:\\soft\\二维码文件传输工具\\测试\\111\\spltImagePath4.png";

        splitImage(  inImagePath, spltImagePath1,spltImagePath2,spltImagePath3, spltImagePath4);

        cleanFFmpeg();
    }
    public static void main2(String[] args) {
        //图片合并
        String imagePath1 ="C:\\soft\\二维码文件传输工具\\测试\\111\\qr_code_0.png";
        String imagePath2 ="C:\\soft\\二维码文件传输工具\\测试\\111\\qr_code_1.png";
        String imagePath3 ="C:\\soft\\二维码文件传输工具\\测试\\111\\qr_code_2.png";
        String imagePath4 ="C:\\soft\\二维码文件传输工具\\测试\\111\\qr_code_3.png";
        String outImagePath = "C:\\soft\\二维码文件传输工具\\测试\\111\\out_qr_code_0111.png";
        concatenatedImage(imagePath1,imagePath2,imagePath3,imagePath4,outImagePath) ;
        cleanFFmpeg();
    }

    public static void main1(String[] args) {
        // 视频文件路径
        String videoFilePath = "C:\\soft\\tesseract-ocr\\text/buqingxi.mp4";
        // 输出目录
        String outputDirPath = "C:\\soft\\tesseract-ocr\\text\\ffmpegPath1\\";
        videoToPic(videoFilePath,outputDirPath);
    }
}
