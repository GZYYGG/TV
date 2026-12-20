package com.fongmi.android.tv;

import android.content.Context;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.startup.Initializer;

import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.event.EventIndex;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.ui.activity.CrashActivity;
import com.github.catvod.bean.Doh;
import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Prefers;
import com.orhanobut.logger.AndroidLogAdapter;
import com.orhanobut.logger.Logger;
import com.orhanobut.logger.PrettyFormatStrategy;

import org.greenrobot.eventbus.EventBus;

import java.util.Collections;
import java.util.List;

import cat.ereza.customactivityoncrash.config.CaocConfig;

/**
 * ============================================================================
 * M5 · 内置订阅的落点
 * ----------------------------------------------------------------------------
 * 替换路径：
 *   app/src/main/java/com/fongmi/android/tv/Startup.java
 *
 * 改动点只有两处：
 *   1. create() 末尾调用 initDefaultConfig()
 *   2. 新增 initDefaultConfig() 方法
 *
 * 其余代码与原文件完全一致，方便后续与上游 rebase 时 diff 干净。
 * ============================================================================
 */
public class Startup implements Initializer<Void> {

    @NonNull
    @Override
    public Void create(@NonNull Context context) {
        CaocConfig.Builder.create().trackActivities(true).backgroundMode(CaocConfig.BACKGROUND_MODE_SILENT).errorActivity(CrashActivity.class).apply();
        Logger.addLogAdapter(new AndroidLogAdapter(PrettyFormatStrategy.newBuilder().methodCount(0).showThreadInfo(false).tag("TV").build()));
        EventBus.builder().addIndex(new EventIndex()).installDefaultEventBus();
        OkHttp.dns().setDoh(() -> Doh.objectFrom(Setting.getDoh()));
        initDefaultConfig();   // ← 新增
        return null;
    }

    /**
     * 首次安装（或配置被清空）时写入默认订阅地址。
     *
     * 依据实测代码：
     *   - 点播配置存在 Room 的 Config 表，type=0，Config.vod() 从 findOne(0) 读取
     *   - 直播配置 type=1，当前选中项记录在 Prefers 的 "config_1"
     *   - Config.create(type, url, name) 会直接 insert；Config.update() 会写
     *     Prefers["config_"+type] 并 save()
     *
     * 必须判空，否则每次冷启动都会重复插入一条配置。
     */
    private void initDefaultConfig() {
        try {
            initConfig(0, BuildConfig.DEFAULT_VOD_URL, "我的影视");
            initConfig(1, BuildConfig.DEFAULT_LIVE_URL, "我的直播");
        } catch (Throwable e) {
            // Initializer 里不要抛异常，否则会影响整个启动流程
            Logger.w("DefaultConfig", e);
        }
    }

    private void initConfig(int type, String url, String name) {
        if (TextUtils.isEmpty(url)) return;

        if (type == 0) {
            // 点播：数据库里没有任何 type=0 的记录才写入
            if (AppDatabase.get().getConfigDao().findOne(0) != null) return;
        } else {
            // 直播：Prefers 里已记录选中地址就不动
            if (!TextUtils.isEmpty(Prefers.getString("config_1"))) return;
        }
        Config.create(type, url, name).update();
    }

    @NonNull
    @Override
    public List<Class<? extends Initializer<?>>> dependencies() {
        return Collections.emptyList();
    }
}