package io.kweave.core.telemetry

/**
 * Structured observability hooks for integrating Kweave into host APM / monitoring dashboards.
 */
public interface KweaveTelemetry {
    public fun onCacheLookup(templateId: String, templateHash: String, hit: Boolean) {}
    public fun onTemplateCompiled(templateId: String, nodeCount: Int, success: Boolean, reason: String? = null) {}
    public fun onTemplateCompiledMetrics(templateId: String, nodeCount: Int, durationMicros: Long, success: Boolean) {}
    public fun onTemplateEvaluated(templateId: String, nodeCount: Int, durationMicros: Long, hidden: Boolean) {}
    public fun onCardDegraded(templateId: String?, reason: String) {}
    public fun onUnknownNode(templateId: String, nodeType: String, usedFallback: Boolean) {}
    public fun onExpressionError(templateId: String, expression: String, reason: String) {}
    public fun onSecurityBlocked(templateId: String, category: String, target: String) {}
    public fun onQuotaExceeded(templateId: String?, quotaName: String, actual: Int, limit: Int) {}
}

public object NoOpKweaveTelemetry : KweaveTelemetry
