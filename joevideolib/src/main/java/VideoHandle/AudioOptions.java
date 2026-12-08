package VideoHandle;


/**
 * 音频配置容器，保存采样率、音量及时间表达式，不执行解析或媒体处理。
 *
 * <p>Copyright (C), 1999-2023
 * <p>创建时间：2025/11/22 14:00
 *
 * @author qfmeng6@163.com
 */
public class AudioOptions {
	/**
	 * 采样率，单位 Hz；默认 44100。
	 */
	private int sampleRates = 44100;//采样率
	/**
	 * 音量倍率，1.0 表示原始音量。
	 */
	private float volume = 1.0f;
	/**
	 * 可为空的开始时间表达式，本类不解析或校验其格式。
	 */
	private String startTime;
	/**
	 * 可为空的持续时间表达式，本类仅保存调用方提供的文本。
	 */
	private String duration;

	/**
	 * 返回采样率，单位 Hz。
	 */
	public int getSampleRates() {
		return sampleRates;
	}

	/**
	 * 设置采样率，单位 Hz；有效范围由后续媒体处理实现决定。
	 */
	public void setSampleRates(int sampleRates) {
		this.sampleRates = sampleRates;
	}

	/**
	 * 返回音量倍率，1.0 表示原始音量。
	 */
	public float getVolume() {
		return volume;
	}

	/**
	 * 保存音量倍率，不在配置对象内执行音频处理。
	 */
	public void setVolume(float volume) {
		this.volume = volume;
	}

	/**
	 * 返回开始时间表达式，未设置时为 null。
	 */
	public String getStartTime() {
		return startTime;
	}

	/**
	 * 原样保存开始时间文本，不进行单位转换。
	 */
	public void setStartTime(String startTime) {
		this.startTime = startTime;
	}

	/**
	 * 返回持续时间表达式，未设置时为 null。
	 */
	public String getDuration() {
		return duration;
	}

	/**
	 * 原样保存持续时间文本，由使用该配置的代码解释。
	 */
	public void setDuration(String duration) {
		this.duration = duration;
	}
}
