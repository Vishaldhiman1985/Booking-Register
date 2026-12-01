package com.example.bookingregister.finance.dev

object HotelPurchaseItems {

    val items = listOf(
        HotelPurchaseItem("rice", "grocery", "Rice", "kg"),
        HotelPurchaseItem("atta", "grocery", "Wheat Flour", "kg"),
        HotelPurchaseItem("maida", "grocery", "Maida", "kg"),
        HotelPurchaseItem("sugar", "grocery", "Sugar", "kg"),
        HotelPurchaseItem("salt", "grocery", "Salt", "kg"),
        HotelPurchaseItem("dal_moong", "grocery", "Moong Dal", "kg"),
        HotelPurchaseItem("dal_arhar", "grocery", "Arhar Dal", "kg"),
        HotelPurchaseItem("dal_urad", "grocery", "Urad Dal", "kg"),

        HotelPurchaseItem("potato", "vegetables", "Potato", "kg"),
        HotelPurchaseItem("onion", "vegetables", "Onion", "kg"),
        HotelPurchaseItem("tomato", "vegetables", "Tomato", "kg"),
        HotelPurchaseItem("capsicum", "vegetables", "Capsicum", "kg"),
        HotelPurchaseItem("spinach", "vegetables", "Spinach", "kg"),
        HotelPurchaseItem("coriander", "vegetables", "Fresh Coriander", "kg"),
        HotelPurchaseItem("ginger", "vegetables", "Ginger", "kg"),
        HotelPurchaseItem("garlic", "vegetables", "Garlic", "kg"),

        HotelPurchaseItem("milk", "dairy", "Milk", "litre"),
        HotelPurchaseItem("curd", "dairy", "Curd", "kg"),
        HotelPurchaseItem("paneer", "dairy", "Paneer", "kg"),
        HotelPurchaseItem("butter", "dairy", "Butter", "kg"),
        HotelPurchaseItem("eggs", "dairy", "Eggs", "piece"),

        HotelPurchaseItem("chicken", "meat", "Chicken", "kg"),
        HotelPurchaseItem("mutton", "meat", "Mutton", "kg"),
        HotelPurchaseItem("fish", "meat", "Fish", "kg"),

        HotelPurchaseItem("bread", "bakery", "Bread", "packet"),
        HotelPurchaseItem("burger_bun", "bakery", "Burger Bun", "piece"),
        HotelPurchaseItem("pizza_base", "bakery", "Pizza Base", "piece"),

        HotelPurchaseItem("tea", "beverages", "Tea Leaves", "kg"),
        HotelPurchaseItem("coffee", "beverages", "Coffee", "kg"),

        HotelPurchaseItem("cooking_oil", "spices", "Cooking Oil", "litre"),
        HotelPurchaseItem("turmeric", "spices", "Turmeric Powder", "kg"),
        HotelPurchaseItem("chilli", "spices", "Red Chilli Powder", "kg"),

        HotelPurchaseItem("floor_cleaner", "cleaning", "Floor Cleaner", "litre"),
        HotelPurchaseItem("toilet_cleaner", "cleaning", "Toilet Cleaner", "litre"),

        HotelPurchaseItem("toothbrush", "guest", "Guest Toothbrush", "piece"),
        HotelPurchaseItem("soap", "guest", "Guest Soap", "piece"),
        HotelPurchaseItem("shampoo", "guest", "Guest Shampoo", "piece"),

        HotelPurchaseItem("bedsheet", "linen", "Bedsheet", "piece"),
        HotelPurchaseItem("pillow_cover", "linen", "Pillow Cover", "piece"),
        HotelPurchaseItem("bath_towel", "linen", "Bath Towel", "piece"),

        HotelPurchaseItem("pool_chlorine", "pool", "Pool Chlorine", "kg"),
        HotelPurchaseItem("printer_paper", "office", "Printer Paper", "ream"),

        HotelPurchaseItem("fuel_lpg_refill", "fuel", "LPG Cylinder Refill", "piece",
            synonyms = listOf("Gas Cylinder", "Cooking Gas", "Gas Refill", "Silendar", "LPG")),
        HotelPurchaseItem("fuel_diesel", "fuel", "Diesel", "litre",
            synonyms = listOf("Generator Diesel", "Generator Fuel")),
        HotelPurchaseItem("fuel_coal", "fuel", "Cooking Coal", "kg",
            synonyms = listOf("Coal", "Koyla", "Kolla", "Koayla"))
    )
}
