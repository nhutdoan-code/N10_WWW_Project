package nhom10.phonenest.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;

@Slf4j
@Configuration
public class AiConfig {
    // ChatClient chính: Gemini. @Primary để các chỗ inject ChatClient không qualifier
    // (ChatService, ChatScopeGuard) luôn nhận Gemini, không nhập nhằng với ollamaChatClient.
    @Primary
    @Bean
    public ChatClient chatClient(ChatClient.Builder builder) {
        return builder.build();
    }
    // ChatClient dự phòng: Qwen 2.5 chạy bằng Ollama
    @Bean(name = "ollamaChatClient")
    public ChatClient ollamaChatClient(
            @Value("${spring.ai.ollama.base-url:http://127.0.0.1:11434}")
            String baseUrl,
            @Value("${spring.ai.ollama.chat.options.model:qwen2.5:3b}")
            String modelName,
            @Value("${phonenest.ai.qwen.timeout-seconds:25}")
            int timeoutSeconds,
            @Value("${phonenest.ai.qwen.num-ctx:8192}")
            int numCtx,
            @Value("${phonenest.ai.qwen.num-predict:600}")
            int numPredict) {
        // Giới hạn thời gian chờ: Qwen treo hoặc quá chậm thì ChatService chuyển sang câu trả lời dự phòng.
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(3));
        requestFactory.setReadTimeout(Duration.ofSeconds(Math.max(5, timeoutSeconds)));
        OllamaApi ollamaApi = OllamaApi.builder()
                .baseUrl(baseUrl)
                .restClientBuilder(RestClient.builder().requestFactory(requestFactory))
                .build();
        OllamaChatOptions options = OllamaChatOptions.builder()
                .model(modelName)
                .temperature(0.4)
                .keepAlive("60m")
                // Prompt (quy tắc + danh sách sản phẩm + voucher + phí ship + lịch sử) thường > 4096 token.
                // Ollama cắt bớt PHẦN ĐẦU khi vượt num_ctx -> mất luôn quy tắc "trả lời bằng tiếng Việt"
                // => Qwen trả lời tiếng Anh/Trung. 8192 đủ chứa toàn bộ; 600 token đầu ra để JSON không bị cụt.
                .numCtx(numCtx)
                .numPredict(numPredict)
                .build();

        OllamaChatModel ollamaChatModel = OllamaChatModel.builder()
                .ollamaApi(ollamaApi)
                .defaultOptions(options)
                .build();
        return ChatClient.create(ollamaChatModel);
    }

    /**
     * Nạp sẵn Qwen vào RAM/GPU ngay khi backend khởi động (chạy nền, không chặn khởi động).
     * Không có bước này, khách đầu tiên rơi vào Qwen phải chờ Ollama nạp model (đo được 20-90 giây).
     * Ollama không chạy hoặc chưa tải model thì chỉ ghi log, backend vẫn chạy bình thường.
     */
    @Bean
    public ApplicationListener<ApplicationReadyEvent> qwenWarmup(
            @Qualifier("ollamaChatClient") ChatClient ollamaChatClient,
            @Value("${phonenest.ai.qwen.warmup:true}") boolean enabled) {
        return event -> {
            if (!enabled) return;
            Thread t = new Thread(() -> {
                long start = System.nanoTime();
                try {
                    ollamaChatClient.prompt().user("Chào").call().content();
                    log.info("[AI] Đã nạp sẵn Qwen trong {} ms", (System.nanoTime() - start) / 1_000_000);
                } catch (Exception e) {
                    log.warn("[AI] Không nạp sẵn được Qwen (Ollama chưa chạy hoặc chưa pull model?): {}", e.getMessage());
                }
            }, "qwen-warmup");
            t.setDaemon(true);
            t.start();
        };
    }
}
