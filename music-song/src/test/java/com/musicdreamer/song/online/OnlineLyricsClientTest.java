package com.musicdreamer.song.online;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.musicdreamer.common.exception.GlobalException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OnlineLyricsClientTest {
    private OnlineMusicClient client;
    private HttpResponse<String> response;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws Exception {
        client = new OnlineMusicClient(new ObjectMapper());
        HttpClient http = mock(HttpClient.class);
        response = mock(HttpResponse.class);
        ReflectionTestUtils.setField(client, "http", http);
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(response);
        when(response.statusCode()).thenReturn(200);
    }

    @Test
    void upstreamBusinessErrorIsNotMissingLyrics() {
        when(response.body()).thenReturn("{\"code\":429,\"message\":\"busy\"}");
        Throwable failure = catchThrowable(() -> client.lyric("123"));
        assertThat(failure).isInstanceOf(GlobalException.class);
        assertThat(((GlobalException) failure).getCode()).isEqualTo(502);
        assertThat(catchThrowable(() -> client.lyricCandidates("测试歌", 20)))
                .isInstanceOf(GlobalException.class);
    }

    @Test
    void confirmedInstrumentalIsMissingLyrics() {
        when(response.body()).thenReturn("{\"code\":200,\"nolyric\":true}");
        assertThat(client.lyric("123")).isEmpty();
    }
}
