package Jni;


/**
 * 颜色数据转换的 JNI 入口，调用前需要能够加载 colorutils 原生库。
 *
 * <p>Copyright (C), 1999-2023
 * <p>创建时间：2025/11/22 13:58
 *
 * @author qfmeng6@163.com
 */
public class ColorUtils {

	/**
	 * 加载所有相关链接库
	 */
	static {
		System.loadLibrary("colorutils");
	}

	/**
	 * 将 RGB 字节数据交给原生实现转换为 YUV 数据。
	 * 具体缓冲区布局和 size 的含义以原生实现为准，本层不做格式或长度校验。
	 * @param rgbs 输入 RGB 字节缓冲区
	 * @param size 传递给原生实现的数据规模参数
	 * @param width 图像宽度，单位像素
	 * @param height 图像高度，单位像素
	 * @return 原生实现返回的转换结果
	 */
	public static native byte[] rgb2yuvfloat(byte[] rgbs, int size, int width, int height);
}
