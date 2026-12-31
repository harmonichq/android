package com.harmonichq.meals

/** One serving of a food that [database] lists, such as FatSecret, with every figure. */
data class Listed(val food: Ingredient, val database: String)

/** A web page an estimate goes by: its [title], its https [address], and what it [gave], in a few words. */
data class Source(val title: String, val address: String, val gave: String)

/** A dish of a restaurant or a food of a maker, looked up (#456): the [food] as he has it. */
sealed interface Looked {
    val food: Ingredient

    /** [database] lists it, and the figures are the database's. */
    data class There(override val food: Ingredient, val database: String) : Looked

    /** The figures are Claude's estimate for one [order] of it, from the web. */
    data class Web(override val food: Ingredient, val order: Order) : Looked
}

/** One order of a dish as it is served: [words] say it, "1 order of 3 tacos", which is [amount] of the food's unit and has [carbs]. [makes] says what makes those up, and [sources] where from. */
data class Order(val words: String, val amount: Double, val carbs: Int, val makes: String, val sources: List<Source>)
