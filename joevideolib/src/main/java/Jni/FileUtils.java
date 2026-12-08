package Jni;

import android.util.Log;

import java.io.File;
import java.io.BufferedWriter;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.IOException;
import java.util.List;



/**
 * 合并清单与目录辅助工具；文件操作是同步的，应在后台线程调用。
 *
 * <p>Copyright (C), 1999-2023
 * <p>创建时间：2025/11/22 13:58
 *
 * @author qfmeng6@163.com
 */
public class FileUtils {

	/**
	 * 兼容旧版清单写入入口，同步委托给 UTF-8 concat 清单写入器。
	 * @param strcontent 输入路径列表
	 * @param filePath 清单所在目录
	 * @param fileName 清单文件名
	 * @throws IllegalStateException 创建或写入清单失败时抛出
	 */
	public static void writeTxtToFile(List<String> strcontent, String filePath, String fileName) {
		try {
			writeConcatFile(strcontent, new File(filePath, fileName));
		} catch (IOException e) {
			throw new IllegalStateException("Unable to write concat file", e);
		}
	}

    /**
     * 按 FFmpeg concat 语法写入 UTF-8 清单；每条路径独立引用并转义单引号。
     * 写入前拒绝换行、回车和 NUL，避免路径被解释为额外清单指令。
     * @param paths 原始输入路径列表
     * @param file 输出清单，存在时会覆盖其内容
     * @throws IOException 路径非法、目录创建失败或写入失败时抛出
     */
    public static void writeConcatFile(List<String> paths, File file) throws IOException {
        // 先验证全部路径，再打开输出文件，防止非法输入截断已有清单。
        for (String path : paths) {
            if (path == null || path.indexOf('\n') >= 0 || path.indexOf('\r') >= 0
                    || path.indexOf('\0') >= 0) {
                throw new IOException("Invalid concat path");
            }
        }
        File parent = file.getAbsoluteFile().getParentFile();
        if (!parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("Unable to create concat directory: " + parent);
        }
        try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(
                new FileOutputStream(file), "UTF-8"))) {
            for (String path : paths) {
                writer.write("file '");
                writer.write(path.replace("'", "'\\''"));
                writer.write("'\n");
            }
        }
    }

	//创建路径
	/**
	 * 旧版文件创建辅助方法，直接拼接目录与文件名；目录参数需自带分隔符。
	 * 异常会被记录，返回值不能用于判断文件是否已成功创建。
	 */
	public static File makeFilePath(String filePath, String fileName) {
		File file = null;
		makeRootDirectory(filePath);
		try {
			file = new File(filePath + fileName);
			if (!file.exists()) {
				file.createNewFile();
			}
		} catch (Exception e) {
			e.printStackTrace();
		}
		return file;
	}

	//创建文件夹
	/**
	 * 旧版单层目录创建辅助方法，使用 mkdir，不递归创建父目录。
	 * 仅异常会写入日志；mkdir 返回 false 时，当前兼容实现不会另行报告失败。
	 */
	public static void makeRootDirectory(String filePath) {
		File file = null;
		try {
			file = new File(filePath);
			if (!file.exists()) {
				file.mkdir();
			}
		} catch (Exception e) {
			Log.i("error:", e + "");
		}
	}
}
