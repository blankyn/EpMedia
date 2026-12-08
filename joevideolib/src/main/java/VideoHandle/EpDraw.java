package VideoHandle;

/**
 *
 * Created by YangJie on 2017/5/23.
 */

/**
 * 单个图片或 GIF 叠加配置，保存位置、尺寸、显示区间及可选图片滤镜。
 *
 * <p>Copyright (C), 1999-2023
 * <p>创建时间：2025/11/22 14:01
 *
 * @author qfmeng6@163.com
 */
public class EpDraw {

	private String picPath;//图片路径
	private int picX;//图片x的位置
	private int picY;//图片y的位置
	private float picWidth;//图片的宽
	private float picHeight;//图片的高
	private boolean isAnimation;//是否是动图

	private String time = "";//起始结束时间

	private String picFilter;//图片滤镜

	/**
	 * 创建全程显示的图片或 GIF 叠加配置，位置和尺寸使用像素。
	 * @param picPath 图片或动画文件路径
	 * @param picX 左上角横坐标
	 * @param picY 左上角纵坐标
	 * @param picWidth 叠加图像宽度
	 * @param picHeight 叠加图像高度
	 * @param isAnimation 是否按循环动画输入处理
	 */
	public EpDraw(String picPath, int picX, int picY, float picWidth, float picHeight, boolean isAnimation) {
		this.picPath = picPath;
		this.picX = picX;
		this.picY = picY;
		this.picWidth = picWidth;
		this.picHeight = picHeight;
		this.isAnimation = isAnimation;
	}

	/**
	 * 创建带显示区间的叠加配置；start 和 end 分别是开始与结束时间，单位秒。
	 * end 是结束时刻，不是持续时间；区间表达式交给 FFmpeg overlay 解释。
	 */
	public EpDraw(String picPath, int picX, int picY, float picWidth, float picHeight, boolean isAnimation,int start,int end) {
		this.picPath = picPath;
		this.picX = picX;
		this.picY = picY;
		this.picWidth = picWidth;
		this.picHeight = picHeight;
		this.isAnimation = isAnimation;
		time = ":enable=between(t\\," + start + "\\," + end + ")";
	}

    /**
     * 复制叠加参数、显示区间及滤镜，隔离调用方在任务排队后的修改。
     */
    EpDraw snapshot() {
        EpDraw copy = new EpDraw(picPath, picX, picY, picWidth, picHeight, isAnimation);
        copy.time = time;
        copy.picFilter = picFilter;
        return copy;
    }

	/**
	 * 返回图片或动画文件路径。
	 */
	public String getPicPath() {
		return picPath;
	}

	/**
	 * 返回叠加图像左上角横坐标，单位像素。
	 */
	public int getPicX() {
		return picX;
	}

	/**
	 * 返回叠加图像左上角纵坐标，单位像素。
	 */
	public int getPicY() {
		return picY;
	}

	/**
	 * 返回传给 scale 滤镜的目标宽度，单位像素。
	 */
	public float getPicWidth() {
		return picWidth;
	}

	/**
	 * 返回传给 scale 滤镜的目标高度，单位像素。
	 */
	public float getPicHeight() {
		return picHeight;
	}

	/**
	 * 返回是否需要按动画输入并配置循环读取。
	 */
	public boolean isAnimation() {
		return isAnimation;
	}

	/**
	 * 返回可直接放在 scale 前的滤镜前缀；非空时自动附加逗号。
	 */
	public String getPicFilter() {
		return picFilter == null ? "" : (picFilter + ",");
	}

	/**
	 * 返回 overlay 的显示区间后缀，未限定区间时为空字符串。
	 */
	public String getTime() {
		return time;
	}

	/**
	 * 设置图片自身的 FFmpeg 滤镜表达式，不包含后续 scale 操作。
	 */
	public void setPicFilter(String picFilter) {
		this.picFilter = picFilter;
	}
}
