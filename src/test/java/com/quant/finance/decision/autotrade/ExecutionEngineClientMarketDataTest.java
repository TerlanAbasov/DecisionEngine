package com.quant.finance.decision.autotrade;

import static org.assertj.core.api.Assertions.assertThat;

import com.quant.finance.decision.client.ExecutionEngineClient;
import feign.Client;
import feign.Feign;
import feign.FeignException;
import feign.Request;
import feign.Response;
import feign.codec.Decoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.openfeign.support.SpringMvcContract;
import tools.jackson.databind.json.JsonMapper;

/** The market-data calls as they go over the wire: query parameters, no body, the long timeouts. */
class ExecutionEngineClientMarketDataTest {

    private final List<Request> sent = new ArrayList<>();
    private final List<Request.Options> options = new ArrayList<>();

    private ExecutionEngineClient client(int status, String body) {
        Client http = (request, requestOptions) -> {
            sent.add(request);
            options.add(requestOptions);
            return Response.builder()
                    .request(request)
                    .status(status)
                    .headers(Map.of("Content-Type", List.of("application/json")))
                    .body(body, StandardCharsets.UTF_8)
                    .build();
        };
        JsonMapper json = JsonMapper.builder().build();
        Decoder decoder = (response, type) -> json.readValue(response.body().asInputStream(), json.constructType(type));
        return Feign.builder()
                .contract(new SpringMvcContract())
                .client(http)
                .encoder((object, type, template) -> template.body(json.writeValueAsString(object)))
                .decoder(decoder)
                .target(ExecutionEngineClient.class, "http://ee");
    }

    @Test
    void barsAreAGetWithQueryParametersAndTheMarketDataTimeouts() {
        ExecutionEngineClient api = client(200, """
                {"symbol":"AAPL","timeframe":"1Min","source":"ib",
                 "bars":[{"time":"2026-12-07T14:59:00Z","open":1,"high":2,"low":0.5,"close":1.5,"volume":100}]}""");

        ExecutionEngineClient.MarketBars bars = api.bars(
                "AAPL",
                "1Min",
                "2026-12-07T00:00:00Z",
                "2026-12-08T00:00:00Z",
                ExecutionEngineClient.MARKET_DATA_TIMEOUTS);

        Request request = sent.get(0);
        assertThat(request.httpMethod()).isEqualTo(Request.HttpMethod.GET);
        assertThat(request.url())
                .startsWith("http://ee/api/v1/market-data/bars?")
                .contains(
                        "symbol=AAPL",
                        "timeframe=1Min",
                        "from=2026-12-07T00%3A00%3A00Z",
                        "to=2026-12-08T00%3A00%3A00Z");
        assertThat(request.body()).isNull();
        assertThat(options.get(0).readTimeoutMillis()).isEqualTo(600_000);
        assertThat(bars.bars()).singleElement().satisfies(bar -> assertThat(bar.close())
                .isEqualTo(1.5));
    }

    @Test
    void subscriptionsArePutPerTimeframeAndPricesCarryTheirSymbols() {
        client(200, "{}")
                .replaceSubscriptions("1Min", new ExecutionEngineClient.SubscriptionRequest(List.of("AAPL", "MSFT")));
        client(200, "{\"source\":\"ib\",\"prices\":{\"AAPL\":201.5}}")
                .prices("AAPL,MSFT", ExecutionEngineClient.MARKET_DATA_TIMEOUTS);

        assertThat(sent.get(0).httpMethod()).isEqualTo(Request.HttpMethod.PUT);
        assertThat(sent.get(0).url()).isEqualTo("http://ee/api/v1/market-data/subscriptions/1Min");
        assertThat(new String(sent.get(0).body(), StandardCharsets.UTF_8))
                .isEqualTo("{\"symbols\":[\"AAPL\",\"MSFT\"]}");
        assertThat(sent.get(1).url()).isEqualTo("http://ee/api/v1/market-data/prices?symbols=AAPL%2CMSFT");
    }

    @Test
    void errorsReadAsExecutionEnginesMessage() {
        ExecutionEngineClient api = client(503, "{\"message\":\"ExecutionEngine is not connected to the IB gateway\"}");

        try {
            api.prices("AAPL", ExecutionEngineClient.MARKET_DATA_TIMEOUTS);
        } catch (FeignException e) {
            assertThat(ExecutionEngineClient.describe(e))
                    .isEqualTo("ExecutionEngine answered 503: ExecutionEngine is not connected to the IB gateway");
            return;
        }
        throw new AssertionError("expected a FeignException");
    }
}
