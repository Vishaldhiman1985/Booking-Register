package com.example.bookingregister.finance.dev

object HotelPurchaseCatalog {

    val categories = listOf(
        HotelPurchaseCategory("grocery", "Grocery"),
        HotelPurchaseCategory("vegetables", "Vegetables & Fruits"),
        HotelPurchaseCategory("dairy", "Milk Products & Eggs"),
        HotelPurchaseCategory("meat", "Chicken, Meat & Fish"),
        HotelPurchaseCategory("bakery", "Bakery & Bread"),
        HotelPurchaseCategory("beverages", "Tea, Coffee & Drinks"),
        HotelPurchaseCategory("spices", "Masala, Oil & Sauces"),
        HotelPurchaseCategory("frozen", "Frozen & Ready-to-Cook Food"),
        HotelPurchaseCategory("kitchen", "Kitchen Equipment & Utensils"),
        HotelPurchaseCategory("disposables", "Packing & Disposable Items"),
        HotelPurchaseCategory("cleaning", "Cleaning Chemicals"),
        HotelPurchaseCategory("housekeeping", "Brooms, Mops & Cleaning Tools"),
        HotelPurchaseCategory("guest", "Guest Toiletries & Amenities"),
        HotelPurchaseCategory("linen", "Bedsheets, Towels & Bedding"),
        HotelPurchaseCategory("laundry", "Laundry Supplies & Equipment"),
        HotelPurchaseCategory("uniforms", "Staff Uniforms & Safety Items"),
        HotelPurchaseCategory("electrical", "Electrical & Lighting Items"),
        HotelPurchaseCategory("plumbing", "Plumbing & Bathroom Fittings"),
        HotelPurchaseCategory("hardware", "Hardware & Repair Materials"),
        HotelPurchaseCategory("furniture", "Furniture & Fixtures"),
        HotelPurchaseCategory("decor", "Decoration & Furnishing Items"),
        HotelPurchaseCategory("pool", "Swimming Pool Supplies"),
        HotelPurchaseCategory("garden", "Gardening Supplies"),
        HotelPurchaseCategory("office", "Office & Stationery"),
        HotelPurchaseCategory("it", "Computers & Electronics"),
        HotelPurchaseCategory("services", "Outsourced Services"),
        HotelPurchaseCategory("alcoholic", "Alcoholic Drinks"),
        HotelPurchaseCategory("fuel", "Fuel (Gas, Diesel & Coal)")
    )

    fun categoryById(id: String): HotelPurchaseCategory? {
        return categories.firstOrNull { it.id == id }
    }
}
