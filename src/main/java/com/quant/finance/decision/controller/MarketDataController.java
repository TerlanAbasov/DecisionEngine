package com.quant.finance.decision.controller;

import com.quant.finance.decision.data.IbkrStatus;
import com.quant.finance.decision.data.MarketDataChannel;
import com.quant.finance.decision.data.MarketDataService;
import com.quant.finance.decision.data.MarketDataSettings;
import com.quant.finance.decision.data.MarketDataSettingsService;
import com.quant.finance.decision.data.YahooChart;
import com.quant.finance.decision.dto.Dtos.PriceSeriesDto;
import com.quant.finance.decision.dto.Dtos.SymbolCoverageDto;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/market-data")
@Slf4j
public class MarketDataController {

    private final MarketDataService service;
    private final MarketDataSettingsService settings;
    private final YahooChart yahoo;

    public MarketDataController(MarketDataService service, MarketDataSettingsService settings, YahooChart yahoo) {
        this.service = service;
        this.settings = settings;
        this.yahoo = yahoo;
    }

    /**
     * The channel backtests and live trading read, whether IBKR (through ExecutionEngine) is available, and whether
     * Yahoo answers (checked at most once a minute).
     */
    @GetMapping("/settings")
    public MarketDataSettingsDto settings() {
        return MarketDataSettingsDto.of(settings.current(), settings.ibkrStatus(), yahoo.status());
    }

    /** Switches channels (ADMIN only); applies from the next read. */
    @PutMapping("/settings")
    public MarketDataSettingsDto updateSettings(@RequestBody MarketDataSettingsRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Body {backtestChannel, liveChannel} is required");
        }
        MarketDataSettings saved = settings.update(
                MarketDataChannel.from(request.backtestChannel()), MarketDataChannel.from(request.liveChannel()));
        return MarketDataSettingsDto.of(saved, settings.ibkrStatus(), yahoo.status());
    }

    public record MarketDataSettingsRequest(String backtestChannel, String liveChannel) {}

    public record MarketDataSettingsDto(
            MarketDataChannel backtestChannel,
            MarketDataChannel liveChannel,
            Instant updatedAt,
            String updatedBy,
            List<MarketDataChannel> channels,
            IbkrStatus ibkr,
            YahooChart.YahooStatus yahoo) {

        static MarketDataSettingsDto of(MarketDataSettings settings, IbkrStatus ibkr, YahooChart.YahooStatus yahoo) {
            return new MarketDataSettingsDto(
                    settings.backtestChannel(),
                    settings.liveChannel(),
                    settings.updatedAt(),
                    settings.updatedBy(),
                    List.of(MarketDataChannel.values()),
                    ibkr,
                    yahoo);
        }
    }

    @GetMapping("/source")
    public Map<String, String> source() {
        return Map.of("source", service.activeSource());
    }

    /** Per-symbol cache coverage (first/last bar, count, freshness) for symbols with stored bars. */
    @GetMapping("/symbols")
    public List<SymbolCoverageDto> symbols() {
        return service.coverage();
    }

    /** OHLCV series for the chart view — resampled to {@code timeframe}, most recent {@code limit} bars. */
    @GetMapping("/bars")
    public PriceSeriesDto bars(
            @RequestParam String symbol,
            @RequestParam(required = false) String timeframe,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate start,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate end,
            @RequestParam(defaultValue = "1500") int limit) {
        return service.priceSeries(symbol, timeframe, start, end, Math.min(Math.max(limit, 50), 5000));
    }

    /**
     * Refresh cached bars for the given symbols. One symbol's fetch failing (bad ticker, data
     * source hiccup) doesn't abort the rest — its value is {@code -1} instead of a bar count.
     */
    @PostMapping("/pull")
    public Map<String, Integer> pull(@RequestParam List<String> symbols) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String symbol : symbols) {
            String normalizedSymbol = symbol.toUpperCase(Locale.ROOT);
            try {
                out.put(normalizedSymbol, service.refresh(normalizedSymbol));
            } catch (RuntimeException e) {
                log.warn(
                        "Pull: {} failed — {}: {}",
                        normalizedSymbol,
                        e.getClass().getSimpleName(),
                        e.getMessage());
                out.put(normalizedSymbol, -1);
            }
        }
        return out;
    }

    /** Permanently drops a symbol's cached bars. Not a universe removal — see /api/universe. */
    @DeleteMapping("/{symbol}")
    public Map<String, Integer> purge(@PathVariable String symbol) {
        return Map.of("deleted", service.purge(symbol.toUpperCase(Locale.ROOT)));
    }
}
