package com.yushou.api.config;

import com.yushou.model.entity.Meeting;
import com.yushou.model.enums.MeetingStatus;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * B3 Step 0 接入校验：模型依赖、飞书回调配置项、MyBatis-Plus 逻辑删除配置。
 */
class Step0WiringTest {

    /** 校验 yushou-api 已能直接引用 yushou-model 的实体与枚举（Step 3/4/5 持久层的前提）。 */
    @Test
    void modelModuleIsOnApiClasspath() {
        assertThat(Meeting.class.getName()).isEqualTo("com.yushou.model.entity.Meeting");
        assertThat(MeetingStatus.values()).isNotEmpty();
        assertThat(MeetingStatus.valueOf("CREATED")).isEqualTo(MeetingStatus.CREATED);
    }

    /**
     * 校验 application.yml：飞书回调密钥只做环境变量占位（默认空值），
     * 以及逻辑删除取 now()/null 以适配实体中的 OffsetDateTime deletedAt（V1：deleted_at IS NULL）。
     */
    @Test
    void applicationYmlDeclaresWebhookAndLogicDeleteSettings() throws Exception {
        List<PropertySource<?>> sources = new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml"));
        assertThat(sources).isNotEmpty();
        PropertySource<?> yml = sources.getFirst();
        assertThat(yml.getProperty("yushou.feishu.verification-token")).isEqualTo("${FEISHU_VERIFICATION_TOKEN:}");
        assertThat(yml.getProperty("yushou.feishu.encrypt-key")).isEqualTo("${FEISHU_ENCRYPT_KEY:}");
        assertThat(yml.getProperty("mybatis-plus.global-config.db-config.logic-delete-value")).isEqualTo("now()");
        assertThat(yml.getProperty("mybatis-plus.global-config.db-config.logic-not-delete-value")).isEqualTo("null");
    }

    /** 校验 FeishuProperties 能按 yushou.feishu.* 绑定环境变量风格的配置项（token / encryptKey）。 */
    @Test
    void feishuWebhookPropertiesBindFromEnvironmentStyleKeys() {
        new ApplicationContextRunner()
                .withUserConfiguration(PropertiesConfig.class)
                .withPropertyValues(
                        "yushou.feishu.verification-token=tok-123",
                        "yushou.feishu.encrypt-key=enc-456")
                .run(context -> {
                    FeishuProperties props = context.getBean(FeishuProperties.class);
                    assertThat(props.getVerificationToken()).isEqualTo("tok-123");
                    assertThat(props.getEncryptKey()).isEqualTo("enc-456");
                });
    }

    @EnableConfigurationProperties(FeishuProperties.class)
    static class PropertiesConfig {
    }
}
