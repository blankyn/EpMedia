package VideoHandle;

/**
 * drawtext 表达式配置；实际字体和文字绘制能力取决于所加载原生库。
 *
 * <p>Copyright (C), 1999-2023
 * <p>创建时间：2025/11/22 14:02
 *
 * @author qfmeng6@163.com
 */
public class EpText {

	private String textFitler;

	/**
	 * 构造 drawtext 表达式，坐标和字号按像素传递；time 为 null 时不限制显示区间。
	 * 文字和字体路径直接进入滤镜表达式，调用方需要提供符合 FFmpeg 语法的内容。
	 */
	public EpText(int x, int y, float size, Color color, String ttf, String text, Time time) {
		this.textFitler = "drawtext=fontfile=" + ttf + ":fontsize=" + size + ":fontcolor=" + color.getColor() + ":x=" + x + ":y=" + y + ":text='" + text + "'" + (time == null ? "" : time.getTime());
	}

	/**
	 * 返回已组装的 drawtext 滤镜文本；方法名保留旧版拼写以兼容调用方。
	 */
	public String getTextFitler() {
		return textFitler;
	}

	/**
	 * 文字显示的开始、结束时刻，单位秒；结束值不是持续时间。
	 */
	public static class Time {
		private String time;

		/**
		 * 构造 between(t, start, end) 显示区间，不在配置层校验先后关系。
		 */
		public Time(int start, int end) {
			this.time = ":enable=between(t\\," + start + "\\," + end + ")";
		}

		/**
		 * 返回可追加到 drawtext 的 enable 表达式。
		 */
		public String getTime() {
			return time;
		}
	}

	/**
	 * FFmpeg 可识别的命名颜色文本。
	 */
	public enum Color {
		Red("Red"), Blue("Blue"), Yellow("Yellow"), Black("Black"), DarkBlue("DarkBlue"),
		Green("Green"), SkyBlue("SkyBlue"), Orange("Orange"), White("White"), Cyan("Cyan");
		private String color;

		/**
		 * 保存传递给 fontcolor 的颜色名称。
		 */
		Color(String color) {
			this.color = color;
		}

		/**
		 * 返回原始颜色名称，不转换为 Android 颜色整数。
		 */
		public String getColor() {
			return color;
		}
	}
}
