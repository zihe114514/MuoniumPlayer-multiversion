package com.muoniumplayer.render.assets;

import lombok.Getter;
import com.muoniumplayer.util.logging.LogManager;
import com.muoniumplayer.util.logging.Logger;

/**
 * 抽象管理器类
 * @since 2023/12/10
 */
public abstract class AbstractManager {

    @Getter
    private final String name;
    public final Logger logger;

    public AbstractManager(String name) {
        this.name = name;
        this.logger = LogManager.getLogger(name);

        this.logger.debug("<init> @ {}", name);
    }

    public abstract void init();

    public abstract void stop();

}
