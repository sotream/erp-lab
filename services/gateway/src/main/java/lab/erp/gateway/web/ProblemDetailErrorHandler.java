package lab.erp.gateway.web;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.codec.HttpMessageWriter;
import org.springframework.http.codec.ServerCodecConfigurer;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.ErrorResponse;
import org.springframework.web.reactive.function.server.ServerResponse;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebExceptionHandler;
import reactor.core.publisher.Mono;

/** Renders every error as RFC 9457 problem+json; never leaks messages or stack traces. */
@Component
@Order(-2) // before Boot's DefaultErrorWebExceptionHandler (-1)
class ProblemDetailErrorHandler implements WebExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ProblemDetailErrorHandler.class);

    private final List<HttpMessageWriter<?>> writers;

    ProblemDetailErrorHandler(ServerCodecConfigurer codecs) {
        this.writers = codecs.getWriters();
    }

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable ex) {
        ServerHttpResponse response = exchange.getResponse();
        if (response.isCommitted()) {
            return Mono.error(ex);
        }
        HttpStatusCode code = ex instanceof ErrorResponse er ? er.getStatusCode()
                : HttpStatusCode.valueOf(hasConnectException(ex) ? 503 : 500);
        if (code.is5xxServerError()) {
            log.error("Request failed: {}", exchange.getRequest().getPath(), ex);
        } else {
            log.debug("Request rejected: {}", exchange.getRequest().getPath(), ex);
        }
        if (ex instanceof ErrorResponse er) {
            response.getHeaders().putAll(er.getHeaders());
        }
        ServerResponse.Context ctx = new ServerResponse.Context() {
            public List<HttpMessageWriter<?>> messageWriters() { return writers; }
            public List<org.springframework.web.reactive.result.view.ViewResolver> viewResolvers() { return List.of(); }
        };
        return ServerResponse.status(code)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .bodyValue(ProblemDetail.forStatus(code))
                .flatMap(r -> r.writeTo(exchange, ctx));
    }

    private static boolean hasConnectException(Throwable ex) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (t instanceof java.net.ConnectException) {
                return true;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return false;
    }
}
