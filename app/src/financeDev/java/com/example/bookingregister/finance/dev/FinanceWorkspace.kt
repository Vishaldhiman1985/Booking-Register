package com.example.bookingregister.finance.dev

import android.content.Context
import android.content.ContextWrapper
import java.security.MessageDigest
import com.example.bookingregister.finance.integration.FinancePreviewAccess

/** File namespaces are stable across property renames. The existing stores and schemas
 * are unchanged. Only catalog definitions (not transactions or user preferences) are shared. */
internal object FinanceWorkspaceNames {
    private val catalog = setOf(
        "finance_dev_global_catalog_settings_v1",
        "finance_dev_catalog_audit_v1",
        "finance_dev_custom_purchase_items_v1",
        "finance_dev_purchase_categories_v1",
        "finance_dev_purchase_unit_preferences_v1"
    )
    fun isCatalog(name: String) = name in catalog
    fun key(hotelId: String, propertyId: String): String {
        require(hotelId.isNotBlank() && propertyId.isNotBlank())
        val identity = "${hotelId.length}:$hotelId${propertyId.length}:$propertyId"
        return MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    fun name(property: FinanceEntryProperty?, name: String): String =
        if (property == null || isCatalog(name)) name else "fin_${key(property.hotelId, property.id)}_$name"
}

/** Application-lifetime context with an immutable, verified property identity.
 * In-flight operations keep the same scope even when a different workspace is opened. */
internal class FinanceWorkspaceContext(base: Context, val property: FinanceEntryProperty) :
    ContextWrapper(base.applicationContext)

internal object FinanceStorage {
    const val PROPERTY_EXTRA = "finance_workspace_property"
    const val TAB_EXTRA = "finance_workspace_tab"
    const val ALL_EXTRA = "finance_workspace_all"
    private const val REGISTRY = "finance_workspace_registry_v1"

    fun property(context: Context): FinanceEntryProperty? = when(context) {
        is FinanceWorkspaceContext -> context.property
        is FinanceDevSafetyActivity -> context.workspaceProperty
        else -> null
    }

    fun context(context: Context): Context {
        if (context.packageName == FinanceDevSafetyGate.EXPECTED_PACKAGE_NAME) return context.applicationContext
        val scope = requireNotNull(property(context)) { "Select a Finance property first" }
        check(FinancePreviewAccess.verifiedHotelId(context) == scope.hotelId) { "Finance owner access changed" }
        return if (context is FinanceWorkspaceContext) context else FinanceWorkspaceContext(context, scope)
    }

    fun forProperty(context: Context, property: FinanceEntryProperty): Context {
        check(FinancePreviewAccess.verifiedHotelId(context) == property.hotelId) { "Finance owner access changed" }
        return FinanceWorkspaceContext(context, property)
    }

    fun name(context: Context, name: String): String {
        if (context.packageName == FinanceDevSafetyGate.EXPECTED_PACKAGE_NAME) return name
        if (FinanceWorkspaceNames.isCatalog(name)) {
            check(FinancePreviewAccess.verifiedHotelId(context) != null) { "Finance owner access changed" }
            return name
        }
        return FinanceWorkspaceNames.name(requireNotNull(property(this.context(context))), name)
    }

    fun prefs(context: Context, name: String, mode: Int = Context.MODE_PRIVATE) =
        context.applicationContext.getSharedPreferences(name(context, name), mode)

    fun databasePath(context: Context, name: String) =
        context.applicationContext.getDatabasePath(name(context, name))

    // Registry stores identities only; it lets consolidated reports and catalog history
    // include previously opened properties even if a property is subsequently archived.
    private fun registry(context: Context, hotelId: String) =
        context.applicationContext.getSharedPreferences(
            REGISTRY + "_" + FinanceWorkspaceNames.key(hotelId, "registry"), Context.MODE_PRIVATE)

    fun register(context: Context, property: FinanceEntryProperty) {
        check(FinancePreviewAccess.verifiedHotelId(context) == property.hotelId)
        check(registry(context, property.hotelId).edit().putString("property:" + property.id, property.name)
            .putString("last", property.id).commit()) { "Could not remember Finance property" }
    }

    fun last(context: Context, hotelId: String): String? {
        check(FinancePreviewAccess.verifiedHotelId(context) == hotelId)
        return registry(context, hotelId).getString("last", null)
    }

    fun known(context: Context, hotelId: String): List<FinanceEntryProperty> {
        check(FinancePreviewAccess.verifiedHotelId(context) == hotelId)
        return registry(context, hotelId).all.mapNotNull { (key, value) ->
            if (!key.startsWith("property:") || value !is String) null
            else FinanceEntryProperty(hotelId, key.removePrefix("property:"), value)
        }
    }
}
