package com.harmonichq.ui.meals

/** A scanner that ends as [next] says at once, or, with none, when the test tells [last]. */
class FakeScanner(var next: Scan? = null) : BarcodeScanner {
    var opened = 0
    var last: (Scan) -> Unit = {}

    override fun scan(onScan: (Scan) -> Unit) {
        opened++
        last = onScan
        next?.let(onScan)
    }
}
