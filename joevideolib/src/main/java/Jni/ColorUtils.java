package Jni;


/**
 * 旧版颜色转换的可选 JNI 扩展点；默认发行包不提供 colorutils 实现。
 * 保留原生方法签名以兼容自行提供该库的宿主，调用前应检查 isAvailable。
 *
 * <p>Copyright (C), 1999-2023
 * <p>创建时间：2025/11/22 13:58
 *
 * @author qfmeng6@163.com
 * @deprecated 默认 SDK 不再将此入口作为可用转换能力提供。
 */
@Deprecated
public class ColorUtils {

    private static final boolean AVAILABLE = loadOptionalLibrary();

    /** 尝试加载宿主提供的可选实现，缺少依赖时不让整个类初始化失败。 */
    private static boolean loadOptionalLibrary() {
        try {
            System.loadLibrary("colorutils");
            return true;
        } catch (UnsatisfiedLinkError | SecurityException error) {
            return false;
        }
    }

    /** 返回宿主提供的 colorutils 库是否已成功加载；默认发行包返回 false。 */
    public static boolean isAvailable() {
        return AVAILABLE;
    }

	/**
	 * 调用宿主提供的旧版原生转换实现；调用前必须确认 isAvailable 为 true。
	 * 具体缓冲区布局和 size 的含义以原生实现为准，本层不做格式或长度校验。
	 * @param rgbs 输入 RGB 字节缓冲区
	 * @param size 传递给原生实现的数据规模参数
	 * @param width 图像宽度，单位像素
	 * @param height 图像高度，单位像素
	 * @return 原生实现返回的转换结果
	 * @throws UnsatisfiedLinkError 宿主未提供可加载的原生库或缺少对应 JNI 方法时抛出
	 */
	public static native byte[] rgb2yuvfloat(byte[] rgbs, int size, int width, int height);
}
