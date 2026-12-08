package VideoHandle;

import android.content.Context;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import Jni.FFmpegCmd;
import Jni.FFmpegCommand;
import Jni.FileUtils;
import Jni.TrackUtils;
import Jni.VideoUitls;


/**
 * 异步媒体编辑入口；调用线程复制配置，后台队列负责探测、文件准备和命令执行。
 *
 * <p>Copyright (C), 1999-2023
 * <p>创建时间：2025/11/22 14:01
 *
 * @author qfmeng6@163.com
 */
public class EpEditor {

	private static final int DEFAULT_WIDTH = 480;//默认输出宽度
	private static final int DEFAULT_HEIGHT = 360;//默认输出高度

	/**
	 * 音视频分离的输出类型：MP3 提取并编码音频，MP4 复制视频并去掉音轨。
	 */
	public enum Format {
		MP3, MP4
	}

	/**
	 * 变速目标：VIDEO 调整视频并移除音频，AUDIO 只调整音频，ALL 同时调整音视频。
	 */
	public enum PTS {
		VIDEO, AUDIO, ALL
	}

	/**
	 * 静态编辑门面，不需要创建实例。
	 */
	private EpEditor() {
	}

	/**
	 * 复制单个视频和输出配置后提交后台处理，调用线程不打开媒体。
	 * @param epVideo 输入视频及剪辑、滤镜、图片叠加配置
	 * @param outputOption 输出路径与编码配置
	 * @param onEditorListener 工作线程进度及终态监听器
	 */
	public static void exec(EpVideo epVideo, OutputOption outputOption, OnEditorListener onEditorListener) {
        final EpVideo video = epVideo.snapshot();
        final OutputOption output = snapshot(outputOption);
        FFmpegCmd.exec(() -> prepareExec(video, output), onEditorListener);
    }

    /**
     * 在后台生成单视频命令并探测进度时长；无需滤镜和输出覆盖选项时优先复制音视频流。
     */
    private static FFmpegCommand prepareExec(EpVideo epVideo, OutputOption outputOption) throws Exception {
		boolean isFilter = false;
		ArrayList<EpDraw> epDraws = epVideo.getEpDraws();
		//开始处理
		CmdList cmd = new CmdList();
		cmd.append("ffmpeg");
		cmd.append("-y");
		if (epVideo.getVideoClip()) {
			cmd.append("-ss").append(epVideo.getClipStart()).append("-t").append(epVideo.getClipDuration()).append("-accurate_seek");
		}
		cmd.append("-i").append(epVideo.getVideoPath());
		//添加图片或者动图
		if (epDraws.size() > 0) {
			for (int i = 0; i < epDraws.size(); i++) {
				if (epDraws.get(i).isAnimation()) {
					cmd.append("-ignore_loop");
					cmd.append(0);
				}
				cmd.append("-i").append(epDraws.get(i).getPicPath());
			}
			cmd.append("-filter_complex");
			StringBuilder filter_complex = new StringBuilder();
			filter_complex.append("[0:v]").append(epVideo.getFilters() != null ? epVideo.getFilters() + "," : "")
					.append("scale=").append(outputOption.width == 0 ? "iw" : outputOption.width).append(":")
					.append(outputOption.height == 0 ? "ih" : outputOption.height)
					.append(outputOption.width == 0 && outputOption.sar == 6 ? "" : ",setdar=" + outputOption.getSar()).append("[outv0];");
			for (int i = 0; i < epDraws.size(); i++) {
				filter_complex.append("[").append(i + 1).append(":0]").append(epDraws.get(i).getPicFilter()).append("scale=").append(epDraws.get(i).getPicWidth()).append(":")
						.append(epDraws.get(i).getPicHeight()).append("[outv").append(i + 1).append("];");
			}
			for (int i = 0; i < epDraws.size(); i++) {
				if (i == 0) {
					filter_complex.append("[outv").append(i).append("]").append("[outv").append(i + 1).append("]");
				} else {
					filter_complex.append("[outo").append(i - 1).append("]").append("[outv").append(i + 1).append("]");
				}
				filter_complex.append("overlay=").append(epDraws.get(i).getPicX()).append(":").append(epDraws.get(i).getPicY())
						.append(epDraws.get(i).getTime());
				if (epDraws.get(i).isAnimation()) {
					filter_complex.append(":shortest=1");
				}
				if (i < epDraws.size() - 1) {
					filter_complex.append("[outo").append(i).append("];");
				}
			}
			cmd.append(filter_complex.toString());
			isFilter = true;
		} else {
			StringBuilder filter_complex = new StringBuilder();
			if (epVideo.getFilters() != null) {
				cmd.append("-filter_complex");
				filter_complex.append(epVideo.getFilters());
				isFilter = true;
			}
			//设置输出分辨率
			if (outputOption.width != 0) {
				if (epVideo.getFilters() != null) {
					filter_complex.append(",scale=").append(outputOption.width).append(":").append(outputOption.height)
							.append(",setdar=").append(outputOption.getSar());
				} else {
					cmd.append("-filter_complex");
					filter_complex.append("scale=").append(outputOption.width).append(":").append(outputOption.height)
							.append(",setdar=").append(outputOption.getSar());
					isFilter = true;
				}
			}
            if (outputOption.width == 0 && outputOption.sar != 6) {
                if (filter_complex.length() == 0) cmd.append("-filter_complex");
                else filter_complex.append(",");
                filter_complex.append("setdar=").append(outputOption.getSar());
                isFilter = true;
            }
			if (!filter_complex.toString().equals("")) {
				cmd.append(filter_complex.toString());
			}
		}

		//输出选项
		cmd.append(outputOption.getOutputInfo().split(" "));
		if (!isFilter && outputOption.getOutputInfo().isEmpty()) {
			cmd.append("-vcodec");
			cmd.append("copy");
			cmd.append("-acodec");
			cmd.append("copy");
		} else {
			cmd.append("-preset");
			cmd.append("superfast");
		}
		cmd.append(outputOption.outPath);
		long duration = VideoUitls.getDuration(epVideo.getVideoPath());
		duration = getOutputDuration(epVideo, duration);
		//执行命令
		return command(cmd, duration);
	}


    /**
     * 以视频剩余时长约束剪辑持续时间，用于进度和音轨补齐。
     * 输入、返回值使用微秒，EpVideo 的剪辑时间使用秒；未知时长或空区间返回 0。
     */
    static long getOutputDuration(EpVideo video, long sourceDuration) {
        if (sourceDuration <= 0 || !video.getVideoClip()) {
            return Math.max(0, sourceDuration);
        }
        long start = (long) (video.getClipStart() * 1000000.0);
        long requested = (long) (video.getClipDuration() * 1000000.0);
        return Math.max(0, Math.min(requested, sourceDuration - Math.max(0, start)));
    }

	/**
	 * 按列表顺序提交有损合并，调用时复制所有输入与输出配置。
	 * 短音轨和静音片段在后台补齐，声道布局按合并策略处理；全静音输入不生成音轨。
	 * @param epVideos 至少两个输入视频，列表顺序决定输出顺序
	 * @param outputOption 输出配置；未指定尺寸时使用默认合并尺寸
	 * @param onEditorListener 工作线程监听器
	 */
	public static void merge(List<EpVideo> epVideos, OutputOption outputOption, OnEditorListener onEditorListener) {
        final List<EpVideo> videos = snapshot(epVideos);
        final OutputOption output = snapshot(outputOption);
        FFmpegCmd.exec(() -> prepareMerge(videos, output), onEditorListener);
    }

    /**
     * 在后台探测轨道、时长和声道数，再构建配对的音视频 concat。
     * 静音片段必须具有已知正时长，避免生成无法结束的静音源。
     */
    private static FFmpegCommand prepareMerge(List<EpVideo> epVideos, OutputOption outputOption) throws Exception {
		boolean[] hasAudio = new boolean[epVideos.size()];
		boolean includeAudio = false;
        int maxChannels = 0;
        int minChannels = Integer.MAX_VALUE;
		for (int i = 0; i < epVideos.size(); i++) {
			MediaExtractor mediaExtractor = new MediaExtractor();
			try {
				mediaExtractor.setDataSource(epVideos.get(i).getVideoPath());
				int audioTrack = TrackUtils.selectAudioTrack(mediaExtractor);
                hasAudio[i] = audioTrack != -1;
                if (hasAudio[i]) {
                    MediaFormat audioFormat = mediaExtractor.getTrackFormat(audioTrack);
                    int channels = audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    if (channels <= 0) throw new IOException("Missing audio channel count");
                    maxChannels = Math.max(maxChannels, channels);
                    minChannels = Math.min(minChannels, channels);
                }
				includeAudio |= hasAudio[i];
			} finally {
				mediaExtractor.release();
			}
		}
		boolean normalizeChannels = includeAudio && (minChannels != maxChannels);
        for (boolean audio : hasAudio) normalizeChannels |= includeAudio && !audio;
        String channelLayout = maxChannels + "c";
        long[] segmentDurations = new long[epVideos.size()];
		long duration = 0;
		boolean durationKnown = true;
		for (int i = 0; i < epVideos.size(); i++) {
			EpVideo video = epVideos.get(i);
			segmentDurations[i] = getOutputDuration(video, FFmpegCmd.getVideoTimelineDuration(video.getVideoPath()));
			if (segmentDurations[i] <= 0) {
				durationKnown = false;
				// 无限静音源会让 concat 无法推进，因此未知时长的静音片段必须提前失败。
				if (includeAudio && !hasAudio[i]) {
					throw new IllegalArgumentException("Invalid media parameters or duration");
				}
			}
			duration += segmentDurations[i];
		}
		if (!durationKnown) duration = 0;
		//设置默认宽高
		outputOption.width = outputOption.width == 0 ? DEFAULT_WIDTH : outputOption.width;
		outputOption.height = outputOption.height == 0 ? DEFAULT_HEIGHT : outputOption.height;
		//判断数量
		if (epVideos.size() > 1) {
			CmdList cmd = new CmdList();
			cmd.append("ffmpeg");
			cmd.append("-y");
			//添加输入标示
			for (EpVideo e : epVideos) {
				if (e.getVideoClip()) {
					cmd.append("-ss").append(e.getClipStart()).append("-t").append(e.getClipDuration()).append("-accurate_seek");
				}
				cmd.append("-i").append(e.getVideoPath());
			}
			for (EpVideo e : epVideos) {
				ArrayList<EpDraw> epDraws = e.getEpDraws();
				if (epDraws.size() > 0) {
					for (EpDraw ep : epDraws) {
						if (ep.isAnimation()) cmd.append("-ignore_loop").append(0);
						cmd.append("-i").append(ep.getPicPath());
					}
				}
			}
			//添加滤镜标识
			cmd.append("-filter_complex");
			StringBuilder filter_complex = new StringBuilder();
			for (int i = 0; i < epVideos.size(); i++) {
				StringBuilder filter = epVideos.get(i).getFilters() == null ? new StringBuilder("") : new StringBuilder(epVideos.get(i).getFilters()).append(",");
				filter_complex.append("[").append(i).append(":v]").append(filter).append("scale=").append(outputOption.width).append(":").append(outputOption.height)
						.append(",setdar=").append(outputOption.getSar()).append("[outv").append(i).append("];");
			}
			//添加标记和处理宽高
			int drawNum = epVideos.size();//图标计数器
			for (int i = 0; i < epVideos.size(); i++) {
				for (int j = 0; j < epVideos.get(i).getEpDraws().size(); j++) {
					filter_complex.append("[").append(drawNum++).append(":0]").append(epVideos.get(i).getEpDraws().get(j).getPicFilter()).append("scale=")
							.append(epVideos.get(i).getEpDraws().get(j).getPicWidth()).append(":").append(epVideos.get(i).getEpDraws().get(j)
							.getPicHeight()).append("[p").append(i).append("a").append(j).append("];");
				}
			}
			//添加图标操作
			for (int i = 0; i < epVideos.size(); i++) {
				for (int j = 0; j < epVideos.get(i).getEpDraws().size(); j++) {
					filter_complex.append("[outv").append(i).append("][p").append(i).append("a").append(j).append("]overlay=")
							.append(epVideos.get(i).getEpDraws().get(j).getPicX()).append(":")
							.append(epVideos.get(i).getEpDraws().get(j).getPicY())
							.append(epVideos.get(i).getEpDraws().get(j).getTime());
					if (epVideos.get(i).getEpDraws().get(j).isAnimation()) {
						filter_complex.append(":shortest=1");
					}
					filter_complex.append("[outv").append(i).append("];");
				}
			}
			// 不单独归零视频时间戳：两个流沿用 FFmpeg 的公共输入原点，保留相对延迟。
            // 片段长度也按该公共时间轴计算，包含视频前导间隔，避免过早截断音频。
			if (includeAudio) {
				for (int i = 0; i < epVideos.size(); i++) {
					if (hasAudio[i]) {
						// 输入时间戳共用 FFmpeg 的输入时间原点；先补齐起始静音，保留原有音轨延迟。
                        filter_complex.append("[").append(i)
                                .append(":a]aresample=44100:async=1:first_pts=0,aformat=sample_fmts=fltp");
                        if (normalizeChannels) filter_complex.append(":channel_layouts=").append(channelLayout);
						if (segmentDurations[i] > 0) {
							filter_complex.append(",apad,atrim=duration=").append(segmentDurations[i] / 1000000.0);
						}
					} else {
						filter_complex.append("anullsrc=r=44100:cl=").append(channelLayout).append(",atrim=duration=")
								.append(segmentDurations[i] / 1000000.0).append(",asetpts=PTS-STARTPTS");
					}
					filter_complex.append("[outa").append(i).append("];");
				}
			}
			for (int i = 0; i < epVideos.size(); i++) {
				filter_complex.append("[outv").append(i).append("]");
				if (includeAudio) filter_complex.append("[outa").append(i).append("]");
			}
            String videoLabel = outputOption.frameRate > 0 ? "[joinedv]" : "[outv]";
            filter_complex.append("concat=n=").append(epVideos.size()).append(":v=1:a=")
                    .append(includeAudio ? "1" : "0").append(videoLabel);
            if (includeAudio) filter_complex.append("[outa]");
            if (outputOption.frameRate > 0) {
                // 不指定 fps 的 start_time，沿用首帧时间起点，避免从零补画面。
                filter_complex.append(";[joinedv]fps=").append(outputOption.frameRate).append("[outv]");
            }
			cmd.append(filter_complex.toString());
			cmd.append("-map").append("[outv]");
			if (includeAudio) cmd.append("-map").append("[outa]");
			cmd.append(outputOption.getOutputInfo().split(" "));
			cmd.append("-vsync").append("vfr").append("-preset").append("superfast").append(outputOption.outPath);
			//执行命令
			return command(cmd, duration);
		} else {
			throw new RuntimeException("Need more than one video");
		}
	}


	/**
	 * 复制输入和输出配置后提交无损拼接；仅保留 Application Context 供后台访问缓存目录。
	 * 输入编码参数需兼容，本入口不应用 EpVideo 上的剪辑、滤镜或叠加效果。
	 */
	public static void mergeByLc(Context context, List<EpVideo> epVideos, OutputOption outputOption, final OnEditorListener onEditorListener) {
        final List<EpVideo> videos = snapshot(epVideos);
        final OutputOption output = snapshot(outputOption);
        final Context application = context.getApplicationContext();
        if (application == null) throw new IllegalArgumentException("Application context is required");
        FFmpegCmd.exec(() -> prepareMergeByLc(application, videos, output), onEditorListener);
    }

    /**
     * 在缓存目录创建本次任务独占的 concat 清单，并构造流复制命令。
     * 准备失败立即删除清单；成功返回后将清单清理责任移交给 FFmpegCommand。
     */
    private static FFmpegCommand prepareMergeByLc(Context context, List<EpVideo> epVideos, OutputOption outputOption) throws Exception {
        File directory = new File(context.getCacheDir(), "EpVideos");
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) {
            throw new IOException("Unable to create concat directory");
        }
        final File concatFile = File.createTempFile("ffmpeg_concat_", ".txt", directory);
        try {
            List<String> paths = new ArrayList<>();
            long duration = 0;
            boolean known = true;
            for (EpVideo video : epVideos) {
                paths.add(video.getVideoPath());
                long value = VideoUitls.getDuration(video.getVideoPath());
                known &= value > 0;
                duration += value;
            }
            FileUtils.writeConcatFile(paths, concatFile);
            CmdList cmd = new CmdList();
            cmd.append("ffmpeg").append("-y").append("-f").append("concat").append("-safe")
                    .append("0").append("-i").append(concatFile.getAbsolutePath())
                    .append("-c").append("copy").append(outputOption.outPath);
            return new FFmpegCommand(cmd.toArray(new String[cmd.size()]), known ? duration : 0,
                    () -> concatFile.delete());
        } catch (Exception error) {
            concatFile.delete();
            throw error;
        }
    }


	/**
	 * 异步添加背景音乐，输入探测和命令构造均在后台完成。
	 * 音量参数是倍率，1 表示原音量、0 表示静音；无原音轨时仍应用背景音乐音量。
	 */
	public static void music(String videoin, String audioin, String output, float videoVolume, float audioVolume, OnEditorListener onEditorListener) {
        FFmpegCmd.exec(() -> prepareMusic(videoin, audioin, output, videoVolume, audioVolume), onEditorListener);
    }

    /**
     * 后台区分有声和静音视频：前者混音，后者映射音乐并应用音量滤镜；视频流保持复制。
     */
    private static FFmpegCommand prepareMusic(String videoin, String audioin, String output, float videoVolume, float audioVolume) throws Exception {
		MediaExtractor mediaExtractor = new MediaExtractor();
		CmdList cmd = new CmdList();
		try {
			mediaExtractor.setDataSource(videoin);
			int at = TrackUtils.selectAudioTrack(mediaExtractor);
			cmd.append("ffmpeg").append("-y").append("-i").append(videoin);
			if (at == -1) {
				int vt = TrackUtils.selectVideoTrack(mediaExtractor);
				float duration = (float) mediaExtractor.getTrackFormat(vt).getLong(MediaFormat.KEY_DURATION) / 1000 / 1000;
				cmd.append("-ss").append("0").append("-t").append(duration).append("-i").append(audioin)
						.append("-map").append("0:v:0").append("-map").append("1:a:0")
						.append("-filter:a").append("volume=" + audioVolume).append("-vcodec").append("copy");
			} else {
				cmd.append("-i").append(audioin).append("-filter_complex")
						.append("[0:a]aformat=sample_fmts=fltp:sample_rates=44100:channel_layouts=stereo,volume=" + videoVolume + "[a0];[1:a]aformat=sample_fmts=fltp:sample_rates=44100:channel_layouts=stereo,volume=" + audioVolume + "[a1];[a0][a1]amix=inputs=2:duration=first[aout]")
						.append("-map").append("[aout]").append("-ac").append("2").append("-c:v")
						.append("copy").append("-map").append("0:v:0");
			}
			cmd.append(output);
		} finally {
			mediaExtractor.release();
		}
		long d = VideoUitls.getDuration(videoin);
		return command(cmd, d);
	}


	/**
	 * 提交音视频分离任务；时长探测延迟到后台，支持输入路径或提取器支持的 URL。
	 */
	public static void demuxer(String videoin, String out, Format format, OnEditorListener onEditorListener) {
        FFmpegCmd.exec(() -> prepareDemuxer(videoin, out, format), onEditorListener);
    }

    /**
     * 生成 MP3 音频提取或 MP4 无声视频复制命令，并探测进度所需时长。
     */
    private static FFmpegCommand prepareDemuxer(String videoin, String out, Format format) throws Exception {
		CmdList cmd = new CmdList();
		cmd.append("ffmpeg").append("-y").append("-i").append(videoin);
		switch (format) {
			case MP3:
				cmd.append("-vn").append("-acodec").append("libmp3lame");
				break;
			case MP4:
				cmd.append("-vcodec").append("copy").append("-an");
				break;
		}
		cmd.append(out);
		long d = VideoUitls.getDuration(videoin);
		return command(cmd, d);
	}


	/**
	 * 异步倒放选定媒体流；仅选择视频时输出无声视频，仅选择音频时输出音频。
	 * 两项均为 false 时，后台准备阶段报告失败。
	 */
	public static void reverse(String videoin, String out, boolean vr, boolean ar, OnEditorListener onEditorListener) {
        FFmpegCmd.exec(() -> prepareReverse(videoin, out, vr, ar), onEditorListener);
    }

    /**
     * 根据倒放标记构建 reverse/areverse 滤镜并显式映射选定流。
     */
    private static FFmpegCommand prepareReverse(String videoin, String out, boolean vr, boolean ar) throws Exception {
		if (!vr && !ar) {
			Log.e("ffmpeg", "parameter error");
			throw new IllegalArgumentException("Invalid media parameters or duration");
		}
		CmdList cmd = new CmdList();
		cmd.append("ffmpeg").append("-y").append("-i").append(videoin).append("-filter_complex");
		String filter = "";
		if (vr) {
			filter += "[0:v]reverse[v];";
		}
		if (ar) {
			filter += "[0:a]areverse[a];";
		}
		cmd.append(filter.substring(0, filter.length() - 1));
		if (vr) {
			cmd.append("-map").append("[v]");
		}
		if (ar) {
			cmd.append("-map").append("[a]");
		}
		if (ar && !vr) {
			cmd.append("-acodec").append("libmp3lame");
		}
		cmd.append("-preset").append("superfast").append(out);
		long d = VideoUitls.getDuration(videoin);
		return command(cmd, d);
	}


	/**
	 * 提交 0.25～4 倍变速任务；参数验证和媒体探测在后台进行。
	 * VIDEO 输出无声视频，AUDIO 保留未变速的视频，ALL 同时调整音视频。
	 */
	public static void changePTS(String videoin, String out, float times, PTS pts, OnEditorListener onEditorListener) {
        FFmpegCmd.exec(() -> prepareChangePTS(videoin, out, times, pts), onEditorListener);
    }

    /**
     * 组合 setpts 和 atempo；超出单段 tempo 范围时分成两段，并按倍率估算输出时长。
     */
    private static FFmpegCommand prepareChangePTS(String videoin, String out, float times, PTS pts) throws Exception {
		if (times < 0.25f || times > 4.0f) {
			Log.e("ffmpeg", "times can only be 0.25 to 4");
			throw new IllegalArgumentException("Invalid media parameters or duration");
		}
		CmdList cmd = new CmdList();
		cmd.append("ffmpeg").append("-y").append("-i").append(videoin);
		String t = "atempo=" + times;
		if (times < 0.5f) {
			t = "atempo=0.5,atempo=" + (times / 0.5f);
		} else if (times > 2.0f) {
			t = "atempo=2.0,atempo=" + (times / 2.0f);
		}
		Log.v("ffmpeg", "atempo:" + t);
		switch (pts) {
			case VIDEO:
				cmd.append("-filter_complex").append("[0:v]setpts=" + (1 / times) + "*PTS").append("-an");
				break;
			case AUDIO:
				cmd.append("-filter:a").append(t);
				break;
			case ALL:
				cmd.append("-filter_complex").append("[0:v]setpts=" + (1 / times) + "*PTS[v];[0:a]" + t + "[a]")
						.append("-map").append("[v]").append("-map").append("[a]");
				break;
		}
		cmd.append("-preset").append("superfast").append(out);
		long d = VideoUitls.getDuration(videoin);
		double dd = d / times;
		long ddd = (long) dd;
		return command(cmd, ddd);
	}


	/**
	 * 异步将视频采样为图片；out 可包含序号占位符，rate 为每秒输出图片数。
	 */
	public static void video2pic(String videoin, String out, int w, int h, float rate, OnEditorListener onEditorListener) {
        FFmpegCmd.exec(() -> prepareVideo2pic(videoin, out, w, h, rate), onEditorListener);
    }

    /**
     * 校验正尺寸及采样率，后台构造 image2 输出命令并读取视频时长。
     */
    private static FFmpegCommand prepareVideo2pic(String videoin, String out, int w, int h, float rate) throws Exception {
		if (w <= 0 || h <= 0) {
			Log.e("ffmpeg", "width and height must greater than 0");
			throw new IllegalArgumentException("Invalid media parameters or duration");
		}
		if(rate <= 0){
			Log.e("ffmpeg", "rate must greater than 0");
			throw new IllegalArgumentException("Invalid media parameters or duration");
		}
		CmdList cmd = new CmdList();
		cmd.append("ffmpeg").append("-y").append("-i").append(videoin)
				.append("-r").append(rate).append("-s").append(w+"x"+h).append("-q:v").append(2)
				.append("-f").append("image2").append("-preset").append("superfast").append(out);
		long d = VideoUitls.getDuration(videoin);
		return command(cmd, d);
	}


	/**
	 * 提交图片序列转视频任务，rate 同时设置序列输入节奏和输出帧率，避免重采样丢图。
	 * videoin 可包含图片序号占位符。
	 */
	public static void pic2video(String videoin, String out, int w, int h, float rate, OnEditorListener onEditorListener) {
        FFmpegCmd.exec(() -> preparePic2video(videoin, out, w, h, rate), onEditorListener);
    }

    /**
     * 生成 image2 输入与 H.264 编码命令；宽高均为正数时才追加尺寸选项。
     * 图片序列无法提供媒体时长时，命令仍可执行，但没有可计算的中间进度。
     */
    private static FFmpegCommand preparePic2video(String videoin, String out, int w, int h, float rate) throws Exception {
		if (w < 0 || h < 0) {
			Log.e("ffmpeg", "width and height must greater than 0");
			throw new IllegalArgumentException("Invalid media parameters or duration");
		}
		if(rate <= 0){
			Log.e("ffmpeg", "rate must greater than 0");
			throw new IllegalArgumentException("Invalid media parameters or duration");
		}
		CmdList cmd = new CmdList();
		cmd.append("ffmpeg").append("-y").append("-f").append("image2")
                .append("-framerate").append(rate).append("-i").append(videoin)
				.append("-vcodec").append("libx264")
				.append("-r").append(rate);
//				.append("-b").append("10M");
				if(w > 0 && h > 0) {
					cmd.append("-s").append(w + "x" + h);
				}
		cmd.append(out);
		long d = VideoUitls.getDuration(videoin);
		return command(cmd, d);
	}



	/**
	 * 可变输出配置；编辑入口在提交时复制各字段，后台默认尺寸不会反写调用方对象。
	 */
	public static class OutputOption {
		static final int ONE_TO_ONE = 1;// 1:1
		static final int FOUR_TO_THREE = 2;// 4:3
		static final int SIXTEEN_TO_NINE = 3;// 16:9
		static final int NINE_TO_SIXTEEN = 4;// 9:16
		static final int THREE_TO_FOUR = 5;// 3:4

		/**
		 * 输出文件路径，交由 FFmpeg 根据扩展名或 outFormat 选择封装格式。
		 */
		String outPath;//输出路径
		/**
		 * 输出帧率；0 表示不追加 -r，沿用 FFmpeg 自动选择。
		 */
		public int frameRate = 0;//帧率
		/**
		 * 输出码率数值，拼接时附加 M 后缀；0 表示不覆盖默认码率。
		 */
		public int bitRate = 0;//比特率(一般设置10M)
		/**
		 * 可选的 -f 格式名称；空字符串表示不显式指定封装格式。
		 */
		public String outFormat = "";// FFmpeg 封装器名称；未指定时由输出路径选择格式。
		/**
		 * 目标宽度，单位像素；0 在单视频流程中表示不主动缩放，在合并中使用默认宽度。
		 */
		private int width = 0;//输出宽度
		/**
		 * 目标高度，单位像素；0 在合并流程中会替换为默认高度。
		 */
		private int height = 0;//输出高度
		/**
		 * 显示宽高比选项编号；未匹配固定编号时使用当前宽高比例。
		 */
		private int sar = 6;//输出宽高比

		/**
		 * 仅记录输出路径，不创建文件，也不探测媒体。
		 */
		public OutputOption(String outPath) {
			this.outPath = outPath;
		}

		/**
		 * 返回传给 setdar 的显示宽高比表达式；固定编号映射失败时使用 width/height。
		 */
		public String getSar() {
			String res;
			switch (sar) {
				case ONE_TO_ONE:
					res = "1/1";
					break;
				case FOUR_TO_THREE:
					res = "4/3";
					break;
				case THREE_TO_FOUR:
					res = "3/4";
					break;
				case SIXTEEN_TO_NINE:
					res = "16/9";
					break;
				case NINE_TO_SIXTEEN:
					res = "9/16";
					break;
				default:
					res = width + "/" + height;
					break;
			}
			return res;
		}

		/**
		 * 设置显示宽高比编号：1 为 1:1，2 为 4:3，3 为 16:9，4 为 9:16，5 为 3:4。
		 */
		public void setSar(int sar) {
			this.sar = sar;
		}

		/**
		 * 拼接显式设置的帧率、码率和封装选项；不会包含输出路径或分辨率滤镜。
		 */
		String getOutputInfo() {
			StringBuilder res = new StringBuilder();
			if (frameRate != 0) {
				res.append(" -r ").append(frameRate);
			}
			if (bitRate != 0) {
				res.append(" -b ").append(bitRate).append("M");
			}
			if (!outFormat.isEmpty()) {
				res.append(" -f ").append(outFormat);
			}
			return res.toString();
		}

		/**
		 * 保存像素宽度，奇数会向下调整为偶数；有效范围由后续执行校验。
		 */
		public void setWidth(int width) {
			if (width % 2 != 0) width -= 1;
			this.width = width;
		}

		/**
		 * 保存像素高度，奇数会向下调整为偶数；应与宽度配合设置。
		 */
		public void setHeight(int height) {
			if (height % 2 != 0) height -= 1;
			this.height = height;
		}
	}

	/**
	 * 兼容字符串命令入口，自动添加首项 ffmpeg，并按普通空格拆分参数。
	 * 此入口不解析 shell 引号；需保留带空格参数时可使用 FFmpegCmd 的数组入口。
	 * @param cmd 不含开头 ffmpeg 的参数文本
	 * @param duration 预计输出时长，单位微秒；0 表示未知
	 * @param onEditorListener 工作线程监听器
	 */
	public static void execCmd(String cmd, long duration, final OnEditorListener onEditorListener) {
		cmd = "ffmpeg " + cmd;
		String[] cmds = cmd.split(" ");
		FFmpegCmd.exec(cmds, duration, new OnEditorListener() {
			@Override
			public void onSuccess() {
				onEditorListener.onSuccess();
			}

			@Override
			public void onFailure() {
				onEditorListener.onFailure();
			}

			@Override
			public void onProgress(final float progress) {
				onEditorListener.onProgress(progress);
			}
		});
	}

    /**
     * 将后台生成的参数列表和微秒时长封装为不可变命令快照。
     */
    private static FFmpegCommand command(CmdList cmd, long duration) {
        return new FFmpegCommand(cmd.toArray(new String[cmd.size()]), duration);
    }

    /**
     * 在调用线程复制列表及命令所需的视频配置，不读取任何媒体。
     */
    private static List<EpVideo> snapshot(List<EpVideo> videos) {
        List<EpVideo> copy = new ArrayList<>();
        for (EpVideo video : videos) copy.add(video.snapshot());
        return copy;
    }

    /**
     * 复制输出路径、尺寸及编码选项，避免排队期间调用方修改配置。
     */
    private static OutputOption snapshot(OutputOption option) {
        OutputOption copy = new OutputOption(option.outPath);
        copy.width = option.width;
        copy.height = option.height;
        copy.sar = option.sar;
        copy.frameRate = option.frameRate;
        copy.bitRate = option.bitRate;
        copy.outFormat = option.outFormat;
        return copy;
    }
}
