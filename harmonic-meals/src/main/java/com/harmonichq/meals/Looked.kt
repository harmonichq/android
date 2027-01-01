package com.harmonichq.meals

/** One serving of a food that [database] lists, such as FatSecret, or that he has saved himself when that is null, with every figure. */
data class Listed(val food: Ingredient, val database: String?)

/** A web page an estimate goes by: its [title], its https [address], and what it [gave], in a few words. */
data class Source(val title: String, val address: String, val gave: String)

/** A dish of a restaurant or a food of a maker, looked up (#456): the [food] as he has it. */
sealed interface Looked {
    val food: Ingredient

    /** [database] lists it, and the figures are the database's. */
    data class There(override val food: Ingredient, val database: String) : Looked

    /** One he has saved (#471), by its own name and figures. It is unsure when how much one of it is was guessed. */
    data class Saved(override val food: Ingredient) : Looked

    /** The figures are Claude's estimate from the web, and [sources] the pages it went by. */
    data class Web(override val food: Ingredient, val sources: List<Source>) : Looked
}
