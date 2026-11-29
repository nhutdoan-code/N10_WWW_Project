package nhom10.phonenest.config;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

@Configuration
public class AiConfig {
    // ChatClient chính: Gemini. @Primary để các chỗ inject ChatClient không qualifier
    // (ChatService, ChatScopeGuard) luôn nhận Gemini, không nhập nhằng với ollamaChatClient.
    @Primary
    @Bean
    public ChatClient chatClient(ChatClient.Builder builder) {
        return builder.build();
    }
    // ChatClient dự phòng: Qwen 2.5 7B chạy bằng Ollama
    @Bean(name = "ollamaChatClient")
    public ChatClient ollamaChatClient(
            @Value("${spring.ai.ollama.base-url:http://127.0.0.1:11434}")
            String baseUrl,
            @Value("${spring.ai.ollama.chat.options.model:qwen2.5:7b}")
            String modelName) {
        OllamaApi ollamaApi = OllamaApi.builder()
                .baseUrl(baseUrl)
                .build();
        OllamaChatOptions options = OllamaChatOptions.builder()
                .model(modelName)
                .temperature(0.4)
                .keepAlive("30m")
                .numCtx(4096)
                .numPredict(256)
                .build();

        OllamaChatModel ollamaChatModel = OllamaChatModel.builder()
                .ollamaApi(ollamaApi)
                .defaultOptions(options)
                .build();
        return ChatClient.create(ollamaChatModel);
    }
}
