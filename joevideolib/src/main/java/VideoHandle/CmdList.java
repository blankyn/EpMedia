package VideoHandle;

import java.util.ArrayList;



/**
 * 按参数边界构建 FFmpeg 的 argv 数组，路径中的空格无需再按 shell 方式拆分。
 *
 * <p>Copyright (C), 1999-2023
 * <p>创建时间：2025/11/22 14:00
 *
 * @author qfmeng6@163.com
 */
public class CmdList extends ArrayList<String> {

	/**
	 * 将字符串作为一个完整 argv 参数加入列表，不拆分路径内的空格。
	 */
	public CmdList append(String s) {
		this.add(s);
		return this;
	}

	/**
	 * 将整数转为十进制文本并作为单个参数追加。
	 */
	public CmdList append(int i) {
		this.add(i + "");
		return this;
	}

	/**
	 * 将浮点数转为文本追加；时间或倍率的单位由前面的 FFmpeg 选项决定。
	 */
	public CmdList append(float f) {
		this.add(f + "");
		return this;
	}

	/**
	 * 保存构建器当前的文本快照，不保留对可变构建器的引用。
	 */
	public CmdList append(StringBuilder sb) {
		this.add(sb.toString());
		return this;
	}

	/**
	 * 逐项追加已有参数数组，跳过仅由普通空格组成的参数。
	 */
	public CmdList append(String[] ss) {
		for (String s:ss) {
			if(!s.replace(" ","").equals("")) {
				this.add(s);
			}
		}
		return this;
	}

	/**
	 * 拼接用于查看的参数文本；结果不是经过 shell 转义的可执行命令。
	 */
	@Override
	public String toString() {
		StringBuilder sb = new StringBuilder();
		for (String s : this) {
			sb.append(" ").append(s);
		}
		return sb.toString();
	}
}
