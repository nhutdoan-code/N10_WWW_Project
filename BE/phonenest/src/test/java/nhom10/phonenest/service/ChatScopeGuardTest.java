package nhom10.phonenest.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class ChatScopeGuardTest {

    private final ChatScopeGuard guard = new ChatScopeGuard();

    @ParameterizedTest
    @DisplayName("Câu tiếp nối / câu lạ / câu ngắn: luôn cho AI trả lời (không bao giờ chặn vì 'chưa rõ')")
    @ValueSource(strings = {"nó có màu gì", "con này sao", "thế còn bản kia", "ok", "?", "rẻ hơn được không",
            "cái nào ngon hơn", "pin trâu ko", "viết thơ về chiếc điện thoại này", "hôm nay giao được không", ""})
    void choQua(String cauHoi) {
        assertThat(guard.kiemTraPhamVi(cauHoi)).isEqualTo(ChatScopeGuard.KetQua.IN_SCOPE);
    }

    @ParameterizedTest
    @DisplayName("Yêu cầu chắc chắn ngoài phạm vi: chặn ngay, không tốn lượt gọi AI")
    @ValueSource(strings = {"giải bài tập đạo hàm giúp mình", "thời tiết hôm nay thế nào", "lịch thi đấu bóng đá tối nay",
            "viết code java tính giai thừa"})
    void chan(String cauHoi) {
        assertThat(guard.kiemTraPhamVi(cauHoi)).isEqualTo(ChatScopeGuard.KetQua.OUT_OF_SCOPE);
    }
}
