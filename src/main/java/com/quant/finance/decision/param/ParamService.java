package com.quant.finance.decision.param;

import com.quant.finance.decision.config.ApplicationProperties;
import com.quant.finance.decision.config.DecisionParam;
import com.quant.finance.decision.telegram.Html;
import com.quant.finance.decision.telegram.TelegramSender;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * DecisionEngine's runtime parameters ({@link DecisionParam}): rows of app_param with scope DECISION are written into
 * {@link ApplicationProperties}, read every 30 s and at once after an API change. Without a row a setting keeps its
 * startup value. Each change publishes a {@link ParamChangedEvent} for the parts that don't read the setting on every
 * use (backtest pool, tick timers, daily summary). If the table can't be read, the values in use stay.
 */
@Slf4j
@Service
public class ParamService {

    public static final String SCOPE = "DECISION";

    private final ParamStore store;
    private final ApplicationProperties properties;
    private final ApplicationEventPublisher events;
    private final Map<DecisionParam, String> defaults = new EnumMap<>(DecisionParam.class);
    private volatile Map<DecisionParam, ParamRow> overrides = new EnumMap<>(DecisionParam.class);
    private final AtomicBoolean unreadableReported = new AtomicBoolean();
    /** Unknown keys and invalid values already warned about, so each is logged once, not every 30 s. */
    private final Set<String> reported = ConcurrentHashMap.newKeySet();

    @Lazy
    @Autowired
    private TelegramSender sender;

    public ParamService(ParamStore store, ApplicationProperties properties, ApplicationEventPublisher events) {
        this.store = store;
        this.properties = properties;
        this.events = events;
        for (DecisionParam param : DecisionParam.values()) {
            defaults.put(param, param.read(properties));
        }
        refresh();
    }

    /** Reads the rows again and applies what changed; unknown keys and invalid values are ignored. */
    @Scheduled(initialDelay = 30_000, fixedDelay = 30_000)
    public synchronized void refresh() {
        List<ParamRow> rows;
        try {
            rows = store.findByScope(SCOPE);
            unreadableReported.set(false);
        } catch (DataAccessException e) {
            if (unreadableReported.compareAndSet(false, true)) {
                log.warn("Parameters: app_param could not be read ({}); keeping the values in use", e.getMessage());
            }
            return;
        }
        Map<DecisionParam, ParamRow> read = new EnumMap<>(DecisionParam.class);
        for (ParamRow row : rows) {
            DecisionParam param = DecisionParam.byKey(row.key()).orElse(null);
            if (param == null) {
                if (reported.add(row.key())) {
                    log.warn("Parameters: unknown key '{}' in app_param ignored", row.key());
                }
                continue;
            }
            try {
                String value = param.normalize(row.value());
                read.put(param, new ParamRow(row.scope(), row.key(), value, row.updatedBy(), row.updatedAt()));
            } catch (IllegalArgumentException e) {
                if (reported.add(param.key() + "=" + row.value())) {
                    log.warn("Parameters: {} ignored, the default is used: {}", param.key(), e.getMessage());
                }
            }
        }
        overrides = read;
        for (DecisionParam param : DecisionParam.values()) {
            String wanted = read.containsKey(param) ? read.get(param).value() : defaults.get(param);
            if (!Objects.equals(param.read(properties), wanted)) {
                param.write(properties, wanted);
                log.info("Parameters: {} = {}{}", param.key(), wanted, read.containsKey(param) ? "" : " (default)");
                events.publishEvent(new ParamChangedEvent(param, wanted));
            }
        }
    }

    public List<ParamDto> list() {
        return Arrays.stream(DecisionParam.values()).map(this::dto).toList();
    }

    /** Sets {@code key} to {@code value} (checked first; 400 with the reason when it isn't valid). */
    public ParamDto set(String key, String value, String user) {
        DecisionParam param = find(key);
        String normalized = param.normalize(value);
        String was = param.read(properties);
        store.save(SCOPE, param.key(), normalized, param.description(), user);
        refresh();
        announce(param, was, normalized, user);
        return dto(param);
    }

    /** Removes {@code key}'s row, so its startup value applies again. */
    public ParamDto reset(String key, String user) {
        DecisionParam param = find(key);
        String was = param.read(properties);
        store.delete(SCOPE, param.key());
        refresh();
        announce(param, was, defaults.get(param) + " (default)", user);
        return dto(param);
    }

    private void announce(DecisionParam param, String was, String now, String user) {
        log.info("Parameter {} changed by {}: {} -> {}", param.key(), user, was, now);
        if (sender != null && !now.equals(was)) {
            sender.notify("⚙️ Parameter <b>" + Html.esc(param.key()) + "</b> changed by " + Html.esc(user) + ": "
                    + Html.esc(was) + " → " + Html.esc(now));
        }
    }

    private DecisionParam find(String key) {
        return DecisionParam.byKey(key)
                .orElseThrow(
                        () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Parameter " + key + " not found"));
    }

    private ParamDto dto(DecisionParam param) {
        ParamRow row = overrides.get(param);
        return new ParamDto(
                SCOPE,
                param.key(),
                param.read(properties),
                defaults.get(param),
                row != null,
                param.kind().name(),
                param.min(),
                param.max(),
                param.description(),
                row != null ? row.updatedBy() : null,
                row != null ? row.updatedAt() : null);
    }
}
