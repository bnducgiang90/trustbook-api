package org.klkt.klktaccouting.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import java.net.URI;

@Component
public class CommerceGateway {
    private final RestClient partner;
    private final String gatewayHost;

    public CommerceGateway(@Value("${TRUSTBOOK_ADAPTER_URL:}") String url,
                            @Value("${TRUSTBOOK_ADAPTER_TOKEN:}") String token,@Value("${TRUSTBOOK_GATEWAY_HOST:}") String gatewayHost){
        this.gatewayHost=gatewayHost;
        var factory=new SimpleClientHttpRequestFactory();factory.setConnectTimeout(3000);factory.setReadTimeout(8000);
        partner=url.isBlank() || token.isBlank()?null:RestClient.builder().requestFactory(factory).baseUrl(url)
            .defaultHeader(HttpHeaders.AUTHORIZATION,"Bearer "+token).build();
    }

    public JsonNode find(JsonNode tax) {
        String normalized=tax.asText().replace("-","");
        if (normalized.length()==13) normalized=normalized.substring(0,10)+"-"+normalized.substring(10);
        if (partner!=null) try {
            var record=partner.get().uri("/tax/{mst}",normalized).retrieve().body(JsonNode.class);
            if (record!=null && normalized.equals(record.path("taxCode").asText()) && record.hasNonNull("name")) {
                var result=JsonNodeFactory.instance.objectNode();
                for (String field:java.util.List.of("taxCode","name","address","status")) {
                    result.put(field,record.path(field).asText(null));
                }
                return result;
            }
        } catch (RestClientException ignored) {
            // A registry outage must allow manual entry.
        }
        return JsonNodeFactory.instance.nullNode();
    }

    public boolean configured() {
        return partner!=null && !gatewayHost.isBlank();
    }

    public JsonNode checkout(JsonNode order) {
        var result=partner.post().uri("/checkout")
                .header("Idempotency-Key",order.required("id").asText()+"-"+order.required("amount").asText())
                .body(order).retrieve().body(JsonNode.class);
        if (result==null || !result.hasNonNull("url")) return JsonNodeFactory.instance.nullNode();
        URI uri=URI.create(result.get("url").asText());
        if (!"https".equalsIgnoreCase(uri.getScheme()) || !gatewayHost.equalsIgnoreCase(uri.getHost()) || uri.getUserInfo()!=null) {
            return JsonNodeFactory.instance.nullNode();
        }
        return JsonNodeFactory.instance.objectNode().put("url",result.get("url").asText());
    }
}
