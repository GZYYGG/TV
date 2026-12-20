package com.fongmi.android.tv.worker;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import com.fongmi.android.tv.BuildConfig;
import com.fongmi.android.tv.api.config.LiveConfig;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.impl.Callback;
import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Prefers;
import com.orhanobut.logger.Logger;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * ============================================================================
 * M6 · 订阅自动更新 Worker
 * ----------------------------------------------------------------------------
 * 新增路径：
 *   app/src/main/java/com/fongmi/android/tv/worker/SubscriptionWorker.java
 *
 * 逻辑：
 *   1. 拉取 BuildConfig 里配置的网关地址（点播 / 直播）
 *   2. 算内容 MD5，与上次保存的 hash 比对
 *   3. 有变化 → 把地址写进 Config → 触发 VodConfig / LiveConfig 热重载
 *   4. 无变化 → 直接结束（不打扰 UI）
 *
 * 安全设计：
 *   - 拉取失败只返回 retry，绝不清空已有配置
 *   - 配置为空时自动补写默认地址（自愈）
 *   - 重载走 BaseConfig.load(Callback)，内部是异步 Task，不阻塞 Worker 线程
 * ============================================================================
 */
public class SubscriptionWorker extends Worker {

    private static final String KEY_HASH_PREFIX = "sub_hash_";
    /** 内容小于该长度视为异常响应（错误页 / 空壳），不覆盖 */
    private static final int MIN_BODY_LENGTH = 16;

    public SubscriptionWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        boolean ok = true;
        try {
            ok &= refresh(0, BuildConfig.DEFAULT_VOD_URL);
        } catch (Throwable e) {
            Logger.w("SubWorker", e);
            ok = false;
        }
        try {
            ok &= refresh(1, BuildConfig.DEFAULT_LIVE_URL);
        } catch (Throwable e) {
            Logger.w("SubWorker", e);
            ok = false;
        }
        return ok ? Result.success() : Result.retry();
    }

    /**
     * @return true 表示本次处理成功（含"无变化"），false 表示需要重试
     */
    private boolean refresh(int type, String url) {
        if (url == null || url.isEmpty()) return true;

        String body;
        try {
            body = OkHttp.string(url);
        } catch (Throwable e) {
            Logger.w("SubWorker", "拉取失败: " + url, e);
            return false;
        }
        if (body == null || body.length() < MIN_BODY_LENGTH) return false;

        // 配置为空时自愈：写入默认地址
        Config config = type == 0 ? Config.vod() : Config.live();
        if (config.isEmpty()) {
            config.setUrl(url);
            config.update();
        }

        String key = KEY_HASH_PREFIX + type;
        String hash = md5(body);
        if (hash.equals(Prefers.getString(key))) return true;   // 内容未变

        Prefers.put(key, hash);
        Logger.i("订阅已变化，热更新 type=" + type);

        Callback callback = new Callback() {
            @Override
            public void success() {
                Logger.i("订阅热更新完成 type=" + type);
            }

            @Override
            public void error() {
                Logger.w("订阅热更新失败 type=" + type);
            }
        };

        try {
            if (type == 0) VodConfig.get().config(config).load(callback);
            else LiveConfig.get().config(config).load(callback);
        } catch (Throwable e) {
            Logger.w("SubWorker", "触发重载失败 type=" + type, e);
            return false;
        }
        return true;
    }

    private static String md5(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Throwable e) {
            return "h" + text.hashCode();
        }
    }
}