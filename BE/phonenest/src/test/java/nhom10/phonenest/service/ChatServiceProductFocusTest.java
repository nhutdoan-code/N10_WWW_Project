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
 * Khách gọi đích danh một máy / hỏi một dòng máy: chatbot phải tập trung đúng máy, đúng dòng
 * (cả khi có AI lẫn khi AI lỗi), không gợi ý lan man và không chèn máy khác cho đủ số lượng.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ChatServiceProductFocusTest {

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

    private final SanPhamDto vivoV40 = sanPham("SP_V40", "vivo", "vivo V40 5G", "12760000", "Snapdragon 7 Gen 3", "Chính 50 MP");
    private final SanPhamDto vivoY36 = sanPham("SP_Y36", "vivo", "vivo Y36", "5190000", "Snapdragon 680", "Chính 50 MP, phụ 2 MP");
    private final SanPhamDto vivoY100 = sanPham("SP_Y100", "vivo", "vivo Y100", "7690000", "Snapdragon 685", "Chính 50 MP");
    private final SanPhamDto s24Ultra = sanPham("SP_S24U", "Samsung", "Samsung Galaxy S24 Ultra", "27990000", "Snapdragon 8 Gen 3", "200 MP");
    private final SanPhamDto s23 = sanPham("SP_S23", "Samsung", "Samsung Galaxy S23", "15990000", "Snapdragon 8 Gen 2", "50 MP");
    private final SanPhamDto fold6 = sanPham("SP_FOLD6", "Samsung", "Samsung Galaxy Z Fold6", "29590000", "Snapdragon 8 Gen 3", "Chính 0 MP, phụ 0 MP + 0 MP");
    private final SanPhamDto flip6 = sanPham("SP_FLIP6", "Samsung", "Samsung Galaxy Z Flip6", "16990000", "Snapdragon 8 Gen 3", "Chính 0 MP, phụ 0 MP");
    private final SanPhamDto a14 = sanPham("SP_A14", "Samsung", "Samsung Galaxy A14 5G", "4200000", "Dimensity 700", "Chính 50 MP");

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(chatService, "apiKey", "test-key");
        ReflectionTestUtils.setField(chatService, "geminiRetryDelayMs", 0L);
        ReflectionTestUtils.setField(chatService, "geminiFallbackModels", "");
        ReflectionTestUtils.setField(chatService, "productTools", mock(nhom10.phonenest.service.ai.PhoneNestProductTools.class));
        when(sanPhamService.list(any(), any(), any(), any(), any(), eq(false)))
                .thenReturn(List.of(vivoY36, vivoV40, vivoY100, fold6, flip6, a14, s23, s24Ultra));
        when(trackingService.preferences(anyString())).thenReturn(new TrackingService.Preferences(List.of(), List.of()));
        // Tìm kiếm ngữ nghĩa trả về cả máy khác (như production) — không được lọt vào câu trả lời.
        when(semanticSearchService.search(anyString(), anyInt())).thenReturn(List.of());
    }

    private ChatDto.Response hoi(String cauHoi) {
        return chatService.chat(new ChatDto.Request(cauHoi, List.of(), "visitor-focus"));
    }

    private org.mockito.stubbing.OngoingStubbing<ChatDto.AiReply> gemini() {
        return when(chatClient.prompt().messages(anyList()).tools(any()).call().entity(ChatDto.AiReply.class));
    }

    private String systemPromptDaGui() {
        @SuppressWarnings({"unchecked", "rawtypes"})
        ArgumentCaptor<List<Message>> cap = (ArgumentCaptor) ArgumentCaptor.forClass(List.class);
        verify(chatClient.prompt(), atLeastOnce()).messages(cap.capture());
        return cap.getValue().get(0).getText();
    }

    @Test
    @DisplayName("AI lỗi: 'thông tin chi tiết của con Vivo V40 5G' -> chỉ Vivo V40 5G, có thông số + điểm mạnh")
    void chiTietMotMay_khiAiLoi() {
        gemini().thenThrow(new ApiException(429, "RESOURCE_EXHAUSTED", "quota"));

        ChatDto.Response res = hoi("cho tôi thông tin chi tiết của con Vivo V40 5G");

        assertThat(res.mode()).isEqualTo("PRODUCT_FOCUS");
        assertThat(res.products()).extracting(SanPhamDto::maSanPham).containsExactly("SP_V40");
        assertThat(res.reply()).contains("vivo V40 5G").contains("Snapdragon 7 Gen 3").contains("Điểm mạnh")
                .doesNotContain("Y36").doesNotContain("Y100").doesNotContain("Dựa trên nhu cầu");
    }

    @Test
    @DisplayName("AI lỗi: 'Điểm mạnh của chiếc Vivo V40 5G' -> chỉ nói về V40")
    void diemManhMotMay_khiAiLoi() {
        gemini().thenThrow(new ApiException(503, "UNAVAILABLE", "overloaded"));

        ChatDto.Response res = hoi("Điểm mạnh của chiếc Vivo V40 5G");

        assertThat(res.products()).extracting(SanPhamDto::maSanPham).containsExactly("SP_V40");
        assertThat(res.reply()).contains("Điểm mạnh").doesNotContain("Y36");
    }

    @Test
    @DisplayName("Có AI: chỉ gửi đúng máy khách hỏi cho AI, kèm chỉ dẫn không giới thiệu máy khác")
    void chiTietMotMay_coAi() {
        gemini().thenReturn(new ChatDto.AiReply("vivo V40 5G nổi bật với chip Snapdragon 7 Gen 3 và pin 5500 mAh.",
                List.of("SP_V40", "SP_Y36"), "TU_VAN"));

        ChatDto.Response res = hoi("cho tôi thông tin chi tiết của con Vivo V40 5G");

        assertThat(res.mode()).isEqualTo("GEMINI_AI");
        assertThat(res.products()).extracting(SanPhamDto::maSanPham).containsExactly("SP_V40");
        String system = systemPromptDaGui();
        assertThat(system).contains("KHÁCH ĐANG HỎI ĐÍCH DANH: vivo V40 5G").contains("SP_V40 | vivo V40 5G")
                .doesNotContain("SP_Y36 |").doesNotContain("SP_Y100 |");
    }

    @Test
    @DisplayName("AI lỗi: 'Các dòng Samsung Galaxy S đáng mua' -> chỉ dòng S, giá cao -> thấp, không chèn thêm cho đủ")
    void dongSanPham_khiAiLoi() {
        gemini().thenThrow(new ApiException(429, "RESOURCE_EXHAUSTED", "quota"));

        ChatDto.Response res = hoi("Các dòng Samsung Galaxy S đáng mua");

        assertThat(res.mode()).isEqualTo("PRODUCT_LINE");
        assertThat(res.products()).extracting(SanPhamDto::maSanPham).containsExactly("SP_S24U", "SP_S23");
        assertThat(res.reply()).contains("Dòng Samsung Galaxy S").contains("2 mẫu")
                .doesNotContain("Fold").doesNotContain("Flip").doesNotContain("A14").doesNotContainPattern("\\b0 MP");
        assertThat(res.reply().indexOf("S24 Ultra")).isLessThan(res.reply().indexOf("Galaxy S23"));
    }

    @Test
    @DisplayName("Có AI: dòng sản phẩm -> AI chỉ nhận đúng các máy của dòng, đã xếp giá giảm dần, kèm chỉ dẫn")
    void dongSanPham_coAi() {
        gemini().thenReturn(new ChatDto.AiReply("Dòng Galaxy S có hai mẫu: S24 Ultra và S23.",
                List.of("SP_S24U", "SP_S23"), "TU_VAN"));

        ChatDto.Response res = hoi("Các dòng Samsung Galaxy S đáng mua");

        assertThat(res.products()).extracting(SanPhamDto::maSanPham).containsExactly("SP_S24U", "SP_S23");
        String system = systemPromptDaGui();
        assertThat(system).contains("KHÁCH HỎI VỀ DÒNG SẢN PHẨM: Samsung Galaxy S")
                .contains("KHÔNG chèn máy thuộc dòng khác")
                .doesNotContain("SP_FOLD6 |").doesNotContain("SP_A14 |");
        assertThat(system.indexOf("SP_S24U |")).isLessThan(system.indexOf("SP_S23 |"));
    }

    @Test
    @DisplayName("Câu hỏi theo nhu cầu (không nêu máy / dòng) vẫn đi luồng gợi ý cũ")
    void cauHoiTheoNhuCau_khongBiAnhHuong() {
        gemini().thenThrow(new ApiException(429, "RESOURCE_EXHAUSTED", "quota"));

        ChatDto.Response res = hoi("gợi ý điện thoại pin trâu");

        assertThat(res.mode()).isEqualTo("KEYWORD_FALLBACK");
    }

    @Test
    @DisplayName("Camera nhập sai '0 MP' không hiện trong dữ liệu gửi AI")
    void cameraKhongHopLe() {
        assertThat(ChatService.cameraSauHopLe("Chính 0 MP, phụ 0 MP + 0 MP")).isNull();
        assertThat(ChatService.cameraSauHopLe("Chính 50 MP, phụ 2 MP")).isEqualTo("Chính 50 MP, phụ 2 MP");
    }

    private static SanPhamDto sanPham(String id, String brand, String name, String gia, String chip, String camera) {
        BigDecimal price = new BigDecimal(gia);
        List<SanPhamDto.PhienBan> pbs = List.of(new SanPhamDto.PhienBan(id + "_PB", id, 8, 256, "Đen", price, price, 5,
                TrangThaiSanPham.DANG_KINH_DOANH, TrangThaiPheDuyet.APPROVED, Boolean.TRUE));
        return new SanPhamDto(id, "L01", "Điện thoại", "TH_" + brand, brand, name, price, "Mô tả " + name,
                new SanPhamDto.ThongSo(new BigDecimal("6.7"), "AMOLED", 120, chip, 12, 256, camera, 32, 5500, 80,
                        "Android 14", true, true, 190),
                5, TrangThaiSanPham.DANG_KINH_DOANH, BigDecimal.valueOf(4.5), null, List.of(), pbs);
    }
}
