package com.zhongyuan.dashboard.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

/**
 * WebSocket/STOMP 配置。
 *
 * 前端连接 /ws-monitor，订阅 /topic/campus-energy 后即可接收后端定时推送的大屏快照。
 *
 * 任务书要求系统具备“无刷新动态跳动”的实时能力，因此本项目使用 STOMP over SockJS：
 * SockJS 负责浏览器兼容和降级连接，STOMP 负责用主题订阅的方式接收后端消息。
 */
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        // 简单内存 broker 足够支撑本项目演示；生产环境可替换为 RabbitMQ 等外部 broker。
        // /topic 是服务端主动广播给前端的通道，CampusEnergyService 会向 /topic/campus-energy 推送快照。
        registry.enableSimpleBroker("/topic");
        registry.setApplicationDestinationPrefixes("/app");
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        // SockJS 兜底可提升浏览器兼容性，Vite 开发代理会把该路径转发到 Spring Boot。
        // 前端 useDashboardData.js 中 new SockJS('/ws-monitor') 与这里的端点保持一致。
        registry.addEndpoint("/ws-monitor")
            .setAllowedOriginPatterns("*")
            .withSockJS();
    }
}
