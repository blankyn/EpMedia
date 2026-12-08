package VideoHandle;

import java.util.ArrayList;



/**
 * 可链式配置的输入视频描述；编辑入口会复制命令所需配置以隔离后续修改。
 *
 * <p>Copyright (C), 1999-2023
 * <p>创建时间：2025/11/22 14:03
 *
 * @author qfmeng6@163.com
 */
public class EpVideo {

	private String videoPath;  //视频地址

	//剪辑
	private boolean isClip = false;//是否剪辑
	private float clipStart;//剪辑开始时间
	private float clipDuration;//剪辑时间

	//滤镜
	private StringBuilder filter;

	//特效
	private ArrayList<EpDraw> epPics;

	//裁剪
	private Crop mCrop;


	/**
	 * 保存输入路径并初始化叠加列表；构造时不打开或探测媒体。
	 */
	public EpVideo(String videoPath) {
		this.videoPath = videoPath;
		epPics = new ArrayList<>();
	}

    /**
     * 复制构建命令需要的剪辑、滤镜和图片配置，供后台任务独立使用。
     */
    EpVideo snapshot() {
        EpVideo copy = new EpVideo(videoPath);
        copy.isClip = isClip;
        copy.clipStart = clipStart;
        copy.clipDuration = clipDuration;
        copy.filter = filter == null ? null : new StringBuilder(filter);
        for (EpDraw draw : epPics) copy.epPics.add(draw.snapshot());
        return copy;
    }

	/**
	 * 取得内部滤镜构建器；已有内容时先追加逗号，供下一项链式配置使用。
	 */
	private StringBuilder getFilter() {
		if (filter == null || filter.toString().equals("")) {
			filter = new StringBuilder();
		} else {
			filter.append(",");
		}
		return filter;
	}

	/**
	 * 返回内部可变滤镜构建器，尚未设置滤镜时可能为 null。
	 * 编辑入口会复制其内容，已排队任务不会跟随之后的修改。
	 */
	public StringBuilder getFilters() {
		return filter;
	}

	/**
	 * 返回输入路径；读取该属性不会访问文件。
	 */
	public String getVideoPath() {
		return videoPath;
	}

	/**
	 * 返回是否已启用时间剪辑。
	 */
	public boolean getVideoClip() {
		return isClip;
	}

	/**
	 * 返回剪辑开始时间，单位秒。
	 */
	public float getClipStart() {
		return clipStart;
	}

	/**
	 * 返回剪辑持续时间，单位秒；该值不是结束时刻。
	 */
	public float getClipDuration() {
		return clipDuration;
	}

	/**
	 * 启用时间剪辑并保存参数，本方法只修改配置，不读取媒体。
	 * @param start 起始时间，单位秒
	 * @param duration 持续时间，单位秒
	 * @return 当前视频配置，便于链式调用
	 */
	public EpVideo clip(float start, float duration) {
		isClip = true;
		this.clipStart = start;
		this.clipDuration = duration;
		return this;
	}


	/**
	 * 按给定旋转角度和镜像标记拼接 transpose、hflip 或 vflip 滤镜。
	 * 支持的组合以本方法列举的分支为准，返回当前配置以便继续叠加效果。
	 */
	public EpVideo rotation(int rotation, boolean isFlip) {
		filter = getFilter();
		if (isFlip) {
			switch (rotation) {
				case 0:
					filter.append("hflip");
					break;
				case 90:
					filter.append("transpose=3");
					break;
				case 180:
					filter.append("vflip");
					break;
				case 270:
					filter.append("transpose=0");
					break;
			}
		} else {
			switch (rotation) {
				case 90:
					filter.append("transpose=2");
					break;
				case 180:
					filter.append("vflip,hflip");
					break;
				case 270:
					filter.append("transpose=1");
					break;
			}
		}
		return this;
	}

	/**
	 * 保存裁剪区域并按调用顺序追加 crop；坐标基于执行到该滤镜时的输入画面。
	 * 前置旋转、缩放等滤镜会改变坐标系，并非始终基于原视频。
	 * 不在此检查区域是否超出输入范围，媒体有效性由后台执行阶段处理。
	 */
	public EpVideo crop(float width, float height, float x, float y) {
		filter = getFilter();
		mCrop = new Crop(width,height,x,y);
		filter.append("crop=" + width + ":" + height + ":" + x + ":" + y);
		return this;
	}

	/**
	 * 返回最近一次设置的裁剪参数，未调用 crop 时为 null。
	 */
	public Crop getCrop(){
		return mCrop;
	}

	/**
	 * 保留旧版文字滤镜拼接接口；实际 drawtext 能力取决于原生库配置。
	 * 字体路径和文字按滤镜语法原样拼接，调用方需自行处理特殊字符。
	 * @deprecated 保留兼容接口，文字能力受当前原生库配置限制
	 */
	@Deprecated
	public EpVideo addText(int x, int y, float size, String color, String ttf, String text) {
		filter = getFilter();
		filter.append("drawtext=fontfile=" + ttf + ":fontsize=" + size + ":fontcolor=" + color + ":x=" + x + ":y=" + y + ":text='" + text + "'");
		return this;
	}

	/**
	 * 将已构造的文字表达式追加到滤镜链；该重载未向外部调用方开放。
	 */
	private EpVideo addText(EpText epText) {
		filter = getFilter();
		filter.append(epText.getTextFitler());
		return this;
	}

	/**
	 * 使用配置时的系统时间生成视频时间文字；类型 1 为时分秒，2 为日期时间，3 为中文日期时间。
	 * 此处只组装 drawtext 表达式，原生库需具备对应文字滤镜和字体支持。
	 */
	public EpVideo addTime(int x, int y, float size, String color, String ttf,int type){
		long time=System.currentTimeMillis()/1000;
		String  str=String.valueOf(time);
		filter = getFilter();
		String ts = "";
		switch (type){
			case 1:
				ts = "%{pts\\:localtime\\:" + str + "\\:%H\\\\\\:%M\\\\\\:%S}";
				break;
			case 2:
				ts = "%{pts\\:localtime\\:" + str + "}";
				break;
			case 3:
				ts = "%{pts\\:localtime\\:" + str + "\\:%Y\\\\年%m\\\\月%d\\\\日\n%H\\\\\\时%M\\\\\\分%S秒}";
				break;
		}
		filter.append("drawtext=fontfile=" + ttf + ":fontsize=" + size + ":fontcolor=" + color + ":x=" + x + ":y=" + y + ":text='"+ts+"'");
		return this;
	}

	/**
	 * 原样追加调用方提供的 FFmpeg 滤镜表达式，可继续链式添加其他效果。
	 */
	public EpVideo addFilter(String ofi) {
		filter = getFilter();
		filter.append(ofi);
		return this;
	}

	/**
	 * 将图片叠加配置加入内部列表；提交编辑任务时才复制其配置。
	 */
	public EpVideo addDraw(EpDraw epDraw) {
		epPics.add(epDraw);
		return this;
	}

	/**
	 * 返回内部可变叠加列表，调用方可以继续编辑；已提交任务使用列表快照。
	 */
	public ArrayList<EpDraw> getEpDraws() {
		return epPics;
	}

	/**
	 * 最近一次 crop 配置的像素区域描述，不直接执行裁剪。
	 */
	public class Crop {
		float width;
		float height;
		float x;
		float y;

		/**
		 * 保存区域宽高和起点，所有值均使用裁剪执行时输入画面的像素坐标。
		 */
		public Crop(float width, float height, float x, float y) {
			this.width = width;
			this.height = height;
			this.x = x;
			this.y = y;
		}

		/**
		 * 返回裁剪区域宽度，单位像素。
		 */
		public float getWidth() {
			return width;
		}

		/**
		 * 返回裁剪区域高度，单位像素。
		 */
		public float getHeight() {
			return height;
		}

		/**
		 * 返回裁剪区域起点横坐标，单位像素。
		 */
		public float getX() {
			return x;
		}

		/**
		 * 返回裁剪区域起点纵坐标，单位像素。
		 */
		public float getY() {
			return y;
		}
	}
}
