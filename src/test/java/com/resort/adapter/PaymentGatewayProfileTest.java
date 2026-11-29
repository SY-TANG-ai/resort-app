package com.resort.adapter;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.ConfigurableEnvironment;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 支付实现的 profile 选择规则（DS-EXT-01 / DS-EXT-02）。
 *
 * 这是最容易在部署时炸、但单元测试又照不到的地方：
 *  - 两个实现都加载 → 注入时 NoUniqueBeanDefinitionException，应用起不来
 *  - 两个都不加载 → NoSuchBeanDefinitionException
 * 这里直接用 ApplicationContextRunner 反复起小型上下文，把规则锁死。
 */
class PaymentGatewayProfileTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(AdapterScanConfig.class)
            .withPropertyValues(
                    "resort.payment.gateway=http://127.0.0.1:1/gateway.do",
                    "resort.payment.app-id=test-app",
                    // 密钥只在真正调用时才解析，这里给占位串即可
                    "resort.payment.private-key=placeholder",
                    "resort.payment.public-key=placeholder");

    @Test
    @DisplayName("DS-EXT-01：dev profile 只加载 Stub 支付实现")
    void devProfileLoadsOnlyStub() {
        runner.withInitializer(context -> activate(context.getEnvironment(), "dev"))
                .run(context -> {
                    assertThat(context).hasSingleBean(PaymentGateway.class);
                    assertThat(context.getBean(PaymentGateway.class)).isInstanceOf(StubPaymentGateway.class);
                });
    }

    @Test
    @DisplayName("DS-EXT-02：cloud profile 只加载支付宝实现")
    void cloudProfileLoadsOnlyAlipay() {
        runner.withInitializer(context -> activate(context.getEnvironment(), "cloud"))
                .run(context -> {
                    assertThat(context).hasSingleBean(PaymentGateway.class);
                    assertThat(context.getBean(PaymentGateway.class)).isInstanceOf(AlipayPaymentGateway.class);
                });
    }

    @Test
    @DisplayName("DS-EXT-01：test profile 也走 Stub（自动化测试不能连真实网关）")
    void testProfileLoadsOnlyStub() {
        runner.withInitializer(context -> activate(context.getEnvironment(), "test"))
                .run(context -> {
                    assertThat(context).hasSingleBean(PaymentGateway.class);
                    assertThat(context.getBean(PaymentGateway.class)).isInstanceOf(StubPaymentGateway.class);
                });
    }

    private static void activate(ConfigurableEnvironment environment, String profile) {
        environment.setActiveProfiles(profile);
    }

    /** 只扫 adapter 包，并补一个 Clock（支付宝实现需要它生成 timestamp）。 */
    @Configuration
    @ComponentScan(basePackageClasses = PaymentGateway.class)
    static class AdapterScanConfig {
        @Bean
        Clock adapterTestClock() {
            return Clock.systemUTC();
        }
    }
}
