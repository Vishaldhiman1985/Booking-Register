package com.bookingregister.reporting

/** Explicit stable-ID mapping supplied by the adapter. No names, inferred categories or master writes. */
class ControlMapping(private val byTypeId:Map<String,ControlGroup>,private val bonfireTypeIds:Set<String> = emptySet(), private val staffComparisons:Map<String,ComparisonBasis> = emptyMap()){
    init { require(byTypeId.keys.none{it.isBlank()}) }
    fun classify(expense:Expense):Expense =
        if(expense.typeId in bonfireTypeIds) expense.copy(kitchen=false,controlGroup=null,staffBasis=null) else if(expense.typeId in staffComparisons && expense.kind!=CostKind.UNKNOWN) expense.copy(controlGroup=ControlGroup.STAFF_WELFARE,staffBasis=staffComparisons[expense.typeId]) else expense.copy(controlGroup=if(expense.kind==CostKind.VARIABLE||expense.kind==CostKind.MIXED)byTypeId[expense.typeId] else null)
}
