package vn.rikkei.libra.ai;

import java.util.List;

public record RecommendationResponse(String query, List<RecommendedBookItem> items, String model) {
}
