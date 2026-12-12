package com.badmintonbooking.booking.service;

import com.badmintonbooking.common.exception.*;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.*;

final class ServiceHttp {
    private ServiceHttp() {}

    static RestClient connect(String url, String key, int seconds) {
        if (key.length() < 32) throw new IllegalArgumentException("SOA_KEY quá ngắn");
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2)).build());
        factory.setReadTimeout(Duration.ofSeconds(seconds));
        return RestClient.builder().baseUrl(url).requestFactory(factory)
                .defaultHeader("X-Service-Key", key).build();
    }

    static <T> T read(RestClient.RequestHeadersSpec<?> request, ParameterizedTypeReference<T> type) {
        try {
            T result = request.retrieve().body(type);
            if (result != null) return result;
        } catch (HttpClientErrorException.NotFound ex) {
            throw new ResourceNotFoundException("Không tìm thấy dữ liệu tại dịch vụ.");
        } catch (HttpClientErrorException.BadRequest ex) {
            throw new BadRequestException("Dữ liệu gửi tới dịch vụ không hợp lệ.");
        } catch (RestClientException ex) {
            throw new ExternalServiceException("Chưa nhận được kết quả từ dịch vụ. Vui lòng tra cứu lại.");
        }
        throw new ExternalServiceException("Dịch vụ trả về phản hồi trống.");
    }
}
