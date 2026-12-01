package nhom10.phonenest.service;

import com.google.genai.errors.ApiException;
import nhom10.phonenest.dto.ChatDto;
import nhom10.phonenest.dto.SanPhamDto;
import nhom10.phonenest.enums.TrangThaiPheDuyet;
import nhom10.phonenest.enums.TrangThaiSanPham;
import nhom10.phonenest.repository.KhuyenMaiRepository;
import nhom10.phonenest.repository.PhiVanChuyenRepository;
import nhom10.phonenest.repository.SanPhamRepository;
import nhom10.phonenest.repository.TinhThanhRepository;
import nhom10.phonenest.service.ai.SemanticSearchService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.Message;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Chatbot phải trả lời được câu hỏi tiếp nối ("nó có màu gì") và giữ tiếng Việt kể cả khi Gemini lỗi
 * 503 (quá tải) / 429 (hết lượt) — tái hiện lỗi sau khi đưa lên phonenest.io.vn.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ChatServiceResilienceTest {

    private static final String VISITOR = "visitor-resilience";

    @Mock private SanPhamService sanPhamService;
    @Mock private SanPhamRepository sanPhamRepository;
    @Mock private KhuyenMaiRepository khuyenMaiRepository;
    @Mock private PhiVanChuyenRepository phiVanChuyenRepository;
    @Mock private TinhThanhRepository tinhThanhRepository;
    @Mock private TrackingService trackingService;
    @Mock(answer = Answers.RETURNS_DEEP_STUBS) private ChatClient chatClient;
    @Mock private SemanticSearchService semanticSearchService;
    @Mock private UserPreferenceAggregationService userPreferenceService;
    @Spy private ChatScopeGuard chatScopeGuard = new ChatScopeGuard();

    @InjectMocks private ChatService chatService;

    private SanPhamDto iphone;
    private SanPhamDto samsung;

    /** Lượt trước: trợ lý vừa tư vấn iPhone (khối ngữ cảnh nội bộ như lichSuDaLuu tạo ra). */
    private final List<ChatDto.Turn> lichSuDaTuVanIphone = List.of(
            new ChatDto.Turn("user", "Tư vấn giúp mình iPhone 15 Pro Max"),
            new ChatDto.Turn("assistant", "iPhone 15 Pro Max có chip A17 Pro mạnh mẽ, camera 48MP rất đẹp."
                    + "\n\n[NGỮ CẢNH SẢN PHẨM ĐÃ TƯ VẤN - NỘI BỘ]\nTên sản phẩm: iPhone 15 Pro Max | Mã nội bộ: SP_IP15"));

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(chatService, "apiKey", "test-key");
        ReflectionTestUtils.setField(chatService, "geminiRetryDelayMs", 0L);
        ReflectionTestUtils.setField(chatService, "geminiFallbackModels", "");
        // Như production: Gemini được gắn công cụ tra cứu sản phẩm (.tools(...)).
        ReflectionTestUtils.setField(chatService, "productTools", mock(nhom10.phonenest.service.ai.PhoneNestProductTools.class));

        iphone = sanPham("SP_IP15", "Apple", "iPhone 15 Pro Max", new BigDecimal("30000000"), List.of(
                phienBan("PB1", 8, 256, "Titan Đen", "30000000", 5),
                phienBan("PB2", 8, 256, "Titan Trắng", "30500000", 3)));
        samsung = sanPham("SP_S24", "Samsung", "Samsung Galaxy S24", new BigDecimal("20000000"), List.of(
                phienBan("PB3", 8, 256, "Xám", "20000000", 4)));

        when(sanPhamService.list(any(), any(), any(), any(), any(), eq(false))).thenReturn(List.of(samsung, iphone));
        when(trackingService.preferences(anyString())).thenReturn(new TrackingService.Preferences(List.of(), List.of()));
        when(semanticSearchService.search(anyString(), anyInt())).thenReturn(List.of());
    }

    private ChatDto.Response hoi(String cauHoi, List<ChatDto.Turn> lichSu) {
        return chatService.chat(new ChatDto.Request(cauHoi, lichSu, VISITOR));
    }

    private org.mockito.stubbing.OngoingStubbing<ChatDto.AiReply> geminiChinh() {
        return when(chatClient.prompt().messages(anyList()).tools(any()).call().entity(ChatDto.AiReply.class));
    }

    @Test
    @DisplayName("Gemini 503 một lần -> tự thử lại và trả lời câu tiếp nối 'nó có màu gì' (không còn UNCLEAR)")
    void geminiQuaTaiMotLan_thuLaiThanhCong() {
        geminiChinh()
                .thenThrow(new ApiException(503, "UNAVAILABLE", "The model is overloaded. Please try again later."))
                .thenReturn(new ChatDto.AiReply("iPhone 15 Pro Max có hai màu: Titan Đen và Titan Trắng bạn nhé.",
                        List.of("SP_IP15"), "TU_VAN"));

        ChatDto.Response res = hoi("nó có màu gì", lichSuDaTuVanIphone);

        assertThat(res.mode()).isEqualTo("GEMINI_AI");
        assertThat(res.reply()).contains("Titan Đen");
        assertThat(res.products()).extracting(SanPhamDto::maSanPham).containsExactly("SP_IP15");

        // Ngữ cảnh gửi AI: biết "nó" là iPhone và có đủ màu/phiên bản thật để trả lời
        @SuppressWarnings({"unchecked", "rawtypes"})
        ArgumentCaptor<List<Message>> cap = (ArgumentCaptor) ArgumentCaptor.forClass(List.class);
        verify(chatClient.prompt(), atLeastOnce()).messages(cap.capture());
        String system = cap.getValue().get(0).getText();
        assertThat(system).contains("Mã nội bộ: SP_IP15 | iPhone 15 Pro Max");
        assertThat(system).contains("Titan Đen").contains("Titan Trắng");
    }

    @Test
    @DisplayName("Gemini lỗi hoàn toàn, không có Qwen -> vẫn trả lời đúng máy đang trao đổi (màu, phiên bản, giá)")
    void geminiLoiHoanToan_traLoiTheoNguCanh() {
        geminiChinh().thenThrow(new ApiException(503, "UNAVAILABLE", "The model is overloaded."));

        ChatDto.Response res = hoi("nó có màu gì", lichSuDaTuVanIphone);

        assertThat(res.mode()).isEqualTo("CONTEXT_FALLBACK");
        assertThat(res.reply()).contains("iPhone 15 Pro Max").contains("Titan Đen").contains("Titan Trắng")
                .doesNotContain("chưa xác định");
        assertThat(res.products()).extracting(SanPhamDto::maSanPham).containsExactly("SP_IP15");
        // 1 lần gọi + 1 lần thử lại, không lặp vô hạn
        verify(chatClient.prompt().messages(anyList()).tools(any()).call(), times(2)).entity(ChatDto.AiReply.class);
    }

    @Test
    @DisplayName("Model chính 429 liên tục -> chuyển sang model Gemini dự phòng")
    void geminiHetLuot_chuyenModelDuPhong() {
        ReflectionTestUtils.setField(chatService, "geminiFallbackModels", "model-du-phong");
        geminiChinh().thenThrow(new ApiException(429, "RESOURCE_EXHAUSTED", "Quota exceeded"));
        when(chatClient.prompt().messages(anyList()).tools(any()).options(any()).call().entity(ChatDto.AiReply.class))
                .thenReturn(new ChatDto.AiReply("Máy có màu Titan Đen và Titan Trắng nhé bạn.", List.of("SP_IP15"), "TU_VAN"));

        ChatDto.Response res = hoi("con này có những màu nào vậy", lichSuDaTuVanIphone);

        assertThat(res.mode()).isEqualTo("GEMINI_AI");
        assertThat(res.reply()).contains("Titan Đen");
    }

    @Test
    @DisplayName("Lỗi cố định (400) không thử lại cùng model")
    void loiCoDinh_khongThuLai() {
        geminiChinh().thenThrow(new ApiException(400, "INVALID_ARGUMENT", "Bad request"));

        hoi("nó có màu gì", lichSuDaTuVanIphone);

        verify(chatClient.prompt().messages(anyList()).tools(any()).call(), times(1)).entity(ChatDto.AiReply.class);
    }

    @Test
    @DisplayName("AI trả lời tiếng Anh -> bị loại, dùng nguồn kế tiếp trả lời tiếng Việt")
    void traLoiTiengAnh_biLoai() {
        geminiChinh().thenReturn(new ChatDto.AiReply(
                "The iPhone 15 Pro Max is available in Black Titanium and White Titanium colors.",
                List.of("SP_IP15"), "TU_VAN"));
        ChatClient qwen = mock(ChatClient.class, Answers.RETURNS_DEEP_STUBS);
        when(qwen.prompt().messages(anyList()).call().entity(ChatDto.AiReply.class))
                .thenReturn(new ChatDto.AiReply("iPhone 15 Pro Max có màu Titan Đen và Titan Trắng bạn nhé.",
                        List.of("SP_IP15"), "TU_VAN"));
        ReflectionTestUtils.setField(chatService, "ollamaChatClient", qwen);

        ChatDto.Response res = hoi("what colors does it have", lichSuDaTuVanIphone);

        assertThat(res.mode()).isEqualTo("QWEN_OLLAMA");
        assertThat(res.reply()).contains("Titan Đen");
    }

    @Test
    @DisplayName("Câu hỏi ngoài phạm vi do AI tự phân loại -> từ chối lịch sự, không gắn sản phẩm")
    void aiPhanLoaiNgoaiPhamVi() {
        geminiChinh().thenReturn(new ChatDto.AiReply(
                "Xin lỗi, mình chỉ hỗ trợ các câu hỏi về sản phẩm và dịch vụ của PhoneNest thôi nhé.",
                List.of(), "NGOAI_PHAM_VI"));

        ChatDto.Response res = hoi("kể cho mình một câu chuyện cổ tích", List.of());

        assertThat(res.mode()).isEqualTo("OUT_OF_SCOPE");
        assertThat(res.products()).isEmpty();
    }

    @Test
    @DisplayName("'có màu đen không' (câu có...không về thuộc tính) không bị trả lời máy móc 'Có nhé! PhoneNest hiện có...'")
    void cauHoiCoKhongVeThuocTinh_diQuaAi() {
        geminiChinh().thenReturn(new ChatDto.AiReply("Có bạn nhé, iPhone 15 Pro Max có bản Titan Đen.",
                List.of("SP_IP15"), "TU_VAN"));

        ChatDto.Response res = hoi("có màu đen không", lichSuDaTuVanIphone);

        assertThat(res.mode()).isEqualTo("GEMINI_AI");
        assertThat(res.reply()).contains("Titan Đen");
    }

    @Test
    @DisplayName("Mỗi câu hỏi chỉ tốn 1 lượt gọi Gemini (không còn lượt kiểm tra phạm vi riêng)")
    void motCauHoiMotLuotGoi() {
        geminiChinh().thenReturn(new ChatDto.AiReply("Máy có màu Titan Đen và Titan Trắng.", List.of("SP_IP15"), "TU_VAN"));

        hoi("nó có màu gì", lichSuDaTuVanIphone);

        verify(chatClient.prompt().messages(anyList()).tools(any()).call(), times(1)).entity(ChatDto.AiReply.class);
        verify(chatClient.prompt(), never()).system(anyString());
    }

    @Test
    @DisplayName("Nhận diện tiếng Việt / tiếng Anh / tiếng Trung")
    void nhanDienTiengViet() {
        assertThat(ChatService.laTiengViet("iPhone 15 Pro Max có hai màu Titan Đen và Titan Trắng, giá từ 30 triệu.")).isTrue();
        assertThat(ChatService.laTiengViet("The iPhone 15 Pro Max comes in Black Titanium and White Titanium.")).isFalse();
        assertThat(ChatService.laTiengViet("这款手机有黑色和白色两种颜色可供选择，价格非常优惠，欢迎购买。")).isFalse();
        assertThat(ChatService.laTiengViet("iPhone 15 Pro Max")).isTrue();
    }

    @Test
    @DisplayName("Phân loại lỗi tạm thời / cố định")
    void phanLoaiLoi() {
        assertThat(ChatService.laLoiTamThoi(new ApiException(503, "UNAVAILABLE", "overloaded"))).isTrue();
        assertThat(ChatService.laLoiTamThoi(new ApiException(429, "RESOURCE_EXHAUSTED", "quota"))).isTrue();
        assertThat(ChatService.laLoiTamThoi(new RuntimeException("wrap", new java.net.SocketTimeoutException("read timed out")))).isTrue();
        assertThat(ChatService.laLoiTamThoi(new ApiException(400, "INVALID_ARGUMENT", "bad"))).isFalse();
        assertThat(ChatService.laLoiTamThoi(new ApiException(404, "NOT_FOUND", "model not found"))).isFalse();
    }

    private static SanPhamDto.PhienBan phienBan(String ma, int ram, int rom, String mau, String gia, int ton) {
        return new SanPhamDto.PhienBan(ma, ma, ram, rom, mau, new BigDecimal(gia), new BigDecimal(gia), ton,
                TrangThaiSanPham.DANG_KINH_DOANH, TrangThaiPheDuyet.APPROVED, Boolean.TRUE);
    }

    private static SanPhamDto sanPham(String id, String brand, String name, BigDecimal price, List<SanPhamDto.PhienBan> pbs) {
        return new SanPhamDto(id, "L01", "Điện thoại", "TH_" + brand, brand, name, price, "Mô tả " + name,
                new SanPhamDto.ThongSo(new BigDecimal("6.7"), "OLED", 120, "Chip " + brand, 8, 256,
                        "48MP + 12MP", 12, 4500, 27, "OS", true, true, 200),
                pbs.stream().mapToInt(SanPhamDto.PhienBan::soLuongTon).sum(), TrangThaiSanPham.DANG_KINH_DOANH,
                BigDecimal.valueOf(4.8), null, List.of(), pbs);
    }
}
