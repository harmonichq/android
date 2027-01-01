package com.harmonichq.meals

/** One serving of a food that [database] lists, such as FatSecret, or that he has saved himself when that is null, with every figure. */
data class Listed(val food: Ingredient, val database: String?)

/** A web page an estimate goes by: its [title], its https [address], and what it [gave], in a few words. */
data class Source(val title: String, val address: String, val gave: String)

/** What a look-up found for a dish of a restaurant or a food of a maker (#456). */
sealed interface Looked {
    /** One dish: the [food] as he has it, and what it is [about], in a few words, when he chooses between several. */
    sealed interface One : Looked {
        val food: Ingredient
        val about: String
    }

    /** [database] lists it, and the figures are the database's. */
    data class There(override val food: Ingredient, val database: String, override val about: String = "") : One

    /** One he has saved (#471), by its own name and figures. It is unsure when how much one of it is was guessed. */
    data class Saved(override val food: Ingredient, override val about: String = "") : One

    /** The figures are Claude's estimate from the web, and [sources] the pages it went by. */
    data class Web(override val food: Ingredient, val sources: List<Source>, override val about: String = "") : One

    /** His words fit each of the [dishes], the best fit first, and it matters which he has: he says so (#471). With [bySize] they are one dish in several sizes. */
    data class Which(val dishes: List<One>, val bySize: Boolean) : Looked
}
