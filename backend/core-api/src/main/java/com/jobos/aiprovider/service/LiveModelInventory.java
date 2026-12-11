package com.jobos.aiprovider.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.aiprovider.adapter.CloudProviderException;
import com.jobos.aiprovider.adapter.ProviderEndpoints;
import com.jobos.aiprovider.entity.ProviderType;
import com.jobos.aiprovider.entity.UserAiProvider;
import com.jobos.aiprovider.catalog.ModelTier;
import org.springframework.stereotype.Component;
import lombok.extern.slf4j.Slf4j;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/** Account-scoped model discovery. Cache contains metadata and a one-way key fingerprint, never a key or user prompt. */
@Component
@Slf4j
public class LiveModelInventory {
    public enum Status { LIVE, STALE, UNAVAILABLE }
    public record Inventory(List<String> models, Status status, Instant fetchedAt, String reason) {}
    private record Key(UUID providerId, ProviderType type, String fingerprint) {}
    private record Entry(Inventory inventory, Instant expiresAt) {}
    private record Rejection(Key key, String model) {}
    private static final Duration TTL = Duration.ofMinutes(30);
    private static final Duration RETRY = Duration.ofMinutes(2);
    private static final Duration STALE_LIMIT = Duration.ofHours(24);
    private static final Duration NOT_FOUND_COOLDOWN = Duration.ofHours(6);
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9._:/-]{1,100}");
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private final Map<Key, Entry> cache = new ConcurrentHashMap<>();
    private final Map<Rejection, Instant> rejected = new ConcurrentHashMap<>();
    private final ProviderEndpoints endpoints;
    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    public LiveModelInventory(ProviderEndpoints endpoints, ObjectMapper mapper) {
        this.endpoints = endpoints; this.mapper = mapper;
    }

    public Inventory get(UserAiProvider provider, String secret) {
        Key key = key(provider, secret);
        Instant now = Instant.now();
        if (cache.size() > 512) cache.entrySet().removeIf(e -> e.getValue().expiresAt().isBefore(now));
        if (rejected.size() > 4096) rejected.entrySet().removeIf(e -> e.getValue().isBefore(now));
        Entry entry = cache.compute(key, (k, old) -> {
            if (old != null && old.expiresAt().isAfter(now)) return old;
            try {
                List<String> models = discover(k.type(), secret);
                return new Entry(new Inventory(models, Status.LIVE, Instant.now(), null), Instant.now().plus(TTL));
            } catch (Exception e) {
                String reason = e instanceof CloudProviderException cloud ? cloud.getKind().name() : "UNREACHABLE";
                log.warn("Model inventory refresh failed for {} ({})", k.type(), reason);
                boolean canReuse = !Set.of("AUTH", "RATE_LIMIT").contains(reason) && old != null
                        && old.inventory().fetchedAt() != null
                        && old.inventory().fetchedAt().plus(STALE_LIMIT).isAfter(now);
                Inventory value = canReuse
                        ? new Inventory(old.inventory().models(), Status.STALE, old.inventory().fetchedAt(), reason)
                        : new Inventory(List.of(), Status.UNAVAILABLE, null, reason);
                return new Entry(value, Instant.now().plus(RETRY));
            }
        });
        var value = entry.inventory();
        return new Inventory(value.models().stream().filter(m -> !isRejected(key,m)).toList(),value.status(),value.fetchedAt(),value.reason());
    }

    public boolean allowed(UserAiProvider provider, String secret, String model) {
        return !isRejected(key(provider, secret), model);
    }

    /** Only a model-specific not-found response quarantines that exact model, for this credential. */
    public Consumer<CloudProviderException> failureHandler(UserAiProvider provider, String secret, String model) {
        Key key = key(provider, secret);
        return failure -> {
            if (failure.getKind() == CloudProviderException.Kind.MODEL_UNAVAILABLE) {
                rejected.put(new Rejection(key, model), Instant.now().plus(NOT_FOUND_COOLDOWN));
                log.warn("Temporarily excluded unavailable {} model {}", key.type(), model);
            }
        };
    }

    private boolean isRejected(Key key,String model) {
        Rejection r=new Rejection(key,model);
        Instant until=rejected.get(r);
        if (until==null) return false;
        if (until.isAfter(Instant.now())) return true;
        rejected.remove(r,until); return false;
    }

    private Key key(UserAiProvider p, String secret) {
        try {
            byte[] hash=MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
            return new Key(p.getId(),p.getProviderType(),HexFormat.of().formatHex(hash));
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException("SHA-256 unavailable"); }
    }

    private List<String> discover(ProviderType type,String secret) throws Exception {
        String base=endpoints.baseUrl(type);
        String path=switch(type) { case GEMINI -> "/v1beta/models"; case ANTHROPIC -> "/v1/models"; default -> "/models"; };
        Map<String,String> headers=switch(type) {
            case GEMINI -> Map.of("x-goog-api-key",secret);
            case ANTHROPIC -> Map.of("x-api-key",secret,"anthropic-version","2023-06-01");
            default -> Map.of("Authorization","Bearer "+secret);
        };
        Set<String> result=new LinkedHashSet<>();
        Set<String> seenCursors=new HashSet<>();
        String cursor="";
        Instant deadline=Instant.now().plusSeconds(15);
        for(int page=0;page<5;page++) {
            if(Instant.now().isAfter(deadline)) throw new IllegalStateException("Inventory deadline exceeded");
            String query=type==ProviderType.GEMINI ? "?pageSize=100" : type==ProviderType.ANTHROPIC ? "?limit=100" : "";
            if(!cursor.isEmpty()) query+=(type==ProviderType.GEMINI?"&pageToken=":"&after_id=")+URLEncoder.encode(cursor,StandardCharsets.UTF_8);
            HttpRequest.Builder builder=HttpRequest.newBuilder(URI.create(base+path+query)).timeout(Duration.ofSeconds(10)).GET();
            headers.forEach(builder::header);
            var response=http.send(builder.build(),HttpResponse.BodyHandlers.ofInputStream());
            try(var body=response.body()) {
                int status=response.statusCode();
                if(status/100!=2) throw new CloudProviderException(switch(status) {
                    case 401,403 -> CloudProviderException.Kind.AUTH;
                    case 429,402 -> CloudProviderException.Kind.RATE_LIMIT;
                    case 404 -> CloudProviderException.Kind.MODEL_UNAVAILABLE;
                    default -> CloudProviderException.Kind.PROVIDER_ERROR;
                },"Model inventory HTTP "+status);
                byte[] bytes=body.readNBytes(MAX_BYTES+1);
                if(bytes.length>MAX_BYTES) throw new IllegalStateException("Inventory too large");
                JsonNode root=mapper.readTree(bytes);
                JsonNode rows=type==ProviderType.GEMINI?root.path("models"):root.isArray()?root:root.path("data");
                if(!rows.isArray()) throw new IllegalStateException("Invalid inventory");
                for(JsonNode row:rows) {
                    String id=type==ProviderType.GEMINI?row.path("name").asText().replaceFirst("^models/",""):row.path("id").asText();
                    if(eligible(type,id,row)) result.add(id);
                }
                cursor=type==ProviderType.GEMINI?root.path("nextPageToken").asText(""):
                        type==ProviderType.ANTHROPIC&&root.path("has_more").asBoolean()?root.path("last_id").asText(""):"";
            }
            if(cursor.isEmpty()) break;
            if(!seenCursors.add(cursor)) throw new IllegalStateException("Repeated inventory cursor");
        }
        return List.copyOf(result);
    }

    static boolean eligible(ProviderType type,String id,JsonNode row) {
        if(!ID.matcher(id).matches() || (type==ProviderType.GEMINI&&!id.matches("[A-Za-z0-9._-]+"))) return false;
        String n=id.toLowerCase(Locale.ROOT);
        if(n.matches(".*(embed|rerank|whisper|transcri|tts|speech|moderation|imagen|veo|image-gen|imagegeneration|flash-image|pro-image|audio|realtime|native-audio|live-|computer-use|deep-research|robotics|guard|safety|dall-e|gpt-image|sora|video|music|search-preview).*")) return false;
        if(row.has("active")&&!row.path("active").asBoolean(true)) return false;
        if(row.path("type").isTextual() && Set.of("embedding","image","audio","rerank","video","moderation","language","code").contains(row.path("type").asText().toLowerCase(Locale.ROOT))) return false;
        if(type==ProviderType.GEMINI) {
            boolean generate=false;
            for(JsonNode m:row.path("supportedGenerationMethods")) if("generateContent".equals(m.asText())) generate=true;
            if(!generate) return false;
        }
        if(type==ProviderType.OPENAI && !n.matches("^(gpt-|o[1-9]|chatgpt-|ft:gpt-).*")) return false;
        JsonNode output=row.path("architecture").path("output_modalities");
        if(output.isArray()) {
            boolean text=false; for(JsonNode m:output) if("text".equals(m.asText())) text=true;
            if(!text) return false;
        }
        return true;
    }

    public static ModelTier tier(String model) {
        String n=model.toLowerCase(Locale.ROOT);
        if(n.matches(".*(flash-lite|flash_lite|haiku|nano|8b|7b|3b|1b|instant|tiny|small).*")&&!n.matches(".*(18b|28b|70b|80b|180b).*")) return ModelTier.FAST;
        if(n.matches(".*(opus|[-/]pro(?:[-.:]|$)|ultra|flagship|[12][0-9]{2}b|70b|405b).*")) return ModelTier.FLAGSHIP;
        if(n.matches(".*(flash|sonnet|mini|medium|versatile|chat|turbo).*")) return ModelTier.BALANCED;
        if(n.matches(".*(gpt-[5-9]|o[1-9]|reasoner|thinking).*")) return ModelTier.FLAGSHIP;
        return ModelTier.BALANCED;
    }

    public static boolean preview(String model) {
        return model.toLowerCase(Locale.ROOT).matches(".*(preview|experimental|[-/]exp(?:[-.:]|$)|alpha|beta|latest-test|deprecated).*");
    }

    /** Version ordering only within a family/tier; it is a heuristic, not a benchmark. */
    public static int version(String model) {
        var m=Pattern.compile("(?:gemini-|gpt-|claude-(?:opus-|sonnet-|haiku-)?|deepseek-v|llama[-_]?|qwen[-_]?)(\\d{1,2})(?:[.-](\\d{1,2})(?!\\d))?",Pattern.CASE_INSENSITIVE).matcher(model);
        if(!m.find()) return 0;
        return Integer.parseInt(m.group(1))*100+(m.group(2)==null?0:Integer.parseInt(m.group(2)));
    }
}
