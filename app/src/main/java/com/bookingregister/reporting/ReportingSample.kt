package com.bookingregister.reporting

import java.time.LocalDate
import java.time.YearMonth

/** Deterministic, explicitly fictional Finance DEV verification fixture. Never persisted. */
data class SampleData(val days:List<Day>,val expenses:List<Expense>,val properties:Map<String,String>)
object ReportingSample {
    fun make(endMonth:YearMonth=YearMonth.from(LocalDate.now()).minusMonths(1)):SampleData {
        val days=mutableListOf<Day>();val costs=mutableListOf<Expense>()
        // The fixture deliberately crosses Indian financial years and includes property filters.
        val names=mapOf("SIM-A" to "Sample Hotel A","SIM-B" to "Sample Hotel B")
        fun portion(total:Long, day:Int, length:Int)=total/length+(if(day.toLong()<=total%length)1L else 0L)
        names.keys.forEachIndexed{p,id->
            for(i in 0..17){
                val m=endMonth.minusMonths((17-i).toLong());val length=m.lengthOfMonth()
                val rooms=if(p==0)10 else 5
                val nights=(length*rooms*(35+i%6*7)/100).coerceAtLeast(1)
                val food=nights*(if(p==0)90000L else 78000L)
                val roomSales=nights*(if(p==0)240000L else 210000L)
                val services=nights*15000L
                val payrollBudget=if(p==0)900000L else 450000L
                val dailyStaff=if(p==0)10L else 5L
                for(d in 1..length){
                    val occ=portion(nights.toLong(),d,length).toInt()
                    val f=portion(food,d,length);val r=portion(roomSales,d,length)
                    days.add(Day(id,m.atDay(d),rooms,occ,r+f+portion(services,d,length),f,true,dailyStaff,r,portion(payrollBudget,d,length)))
                }
                fun cost(code:String,name:String,category:String,total:Long,kind:CostKind,group:ControlGroup?,kitchen:Boolean=false,basis:ComparisonBasis?=null){
                    // Allocate incurred costs over covered service days; preserve integer paise.
                    for(d in 1..length){
                        val amount=portion(total,d,length)
                        if(amount>0)costs.add(Expense("$id:$m:$code:$d",id,m.atDay(d),amount,category,name,kind,kitchen,group,code,basis))
                    }
                }
                val inflation=if(i==17)112 else 100-i.coerceAtMost(10)
                val scale=if(p==0)1L else 2L
                cost("ingredients","Food ingredients","Kitchen supplies",food*inflation/250,CostKind.VARIABLE,ControlGroup.KITCHEN,true)
                cost("gas","Cooking LPG","Cooking fuel",food*6/100,CostKind.VARIABLE,ControlGroup.KITCHEN,true)
                cost("coal","Cooking coal","Cooking fuel",food*2/100,CostKind.VARIABLE,ControlGroup.KITCHEN,true)
                cost("bonfire","Bonfire firewood","Guest recreation",300000L/scale,CostKind.VARIABLE,null,false)
                cost("laundry","Room laundry","Housekeeping",nights*12500L*inflation/100,CostKind.VARIABLE,ControlGroup.HOUSEKEEPING)
                cost("chemicals","Cleaning chemicals","Housekeeping",nights*4200L,CostKind.VARIABLE,ControlGroup.HOUSEKEEPING)
                cost("amenities","Guest amenities","Housekeeping",nights*3600L,CostKind.VARIABLE,ControlGroup.HOUSEKEEPING)
                cost("electricity","Electricity","Utilities",400000L/scale+nights*8500L*inflation/100,CostKind.MIXED,ControlGroup.UTILITIES)
                cost("water","Water","Utilities",nights*4400L,CostKind.MIXED,ControlGroup.UTILITIES)
                cost("kitchen_salary","Kitchen salaries","Payroll",4200000L/scale,CostKind.FIXED,ControlGroup.STAFF_WELFARE,true,ComparisonBasis.FOOD)
                cost("housekeeping_salary","Housekeeping salaries","Payroll",1800000L/scale,CostKind.FIXED,ControlGroup.STAFF_WELFARE,false,ComparisonBasis.OCCUPIED)
                cost("reception_salary","Reception salaries","Payroll",1200000L/scale,CostKind.FIXED,ControlGroup.STAFF_WELFARE,false,ComparisonBasis.ROOM_SALES)
                cost("management_salary","Management salaries","Payroll",1500000L/scale,CostKind.FIXED,ControlGroup.STAFF_WELFARE,false,ComparisonBasis.REVENUE)
                cost("maintenance_salary","Maintenance salaries","Payroll",800000L/scale,CostKind.FIXED,ControlGroup.STAFF_WELFARE,false,ComparisonBasis.BUDGET)
                cost("overtime","Overtime","Payroll",250000L/scale,CostKind.VARIABLE,ControlGroup.STAFF_WELFARE,false,ComparisonBasis.REVENUE)
                cost("temp","Temporary labour","Payroll",150000L/scale,CostKind.VARIABLE,ControlGroup.STAFF_WELFARE,false,ComparisonBasis.REVENUE)
                cost("bonus","Incentives and bonuses","Payroll",100000L/scale,CostKind.VARIABLE,ControlGroup.STAFF_WELFARE,false,ComparisonBasis.REVENUE)
                cost("staff_food","Staff food","Staff welfare",dailyStaff*length*8000L,CostKind.VARIABLE,ControlGroup.STAFF_WELFARE,false,ComparisonBasis.STAFF)
                cost("staff_transport","Staff transport","Staff welfare",120000L/scale,CostKind.VARIABLE,ControlGroup.STAFF_WELFARE,false,ComparisonBasis.STAFF)
                cost("staff_accommodation","Staff accommodation","Staff welfare",300000L/scale,CostKind.MIXED,ControlGroup.STAFF_WELFARE,false,ComparisonBasis.STAFF)
                cost("repairs","General repairs","Maintenance",roomSales*2/100,CostKind.MIXED,ControlGroup.MAINTENANCE)
                cost("lease","Lease","Property overhead",13800000L/scale,CostKind.FIXED,null)
            }
        }
        return SampleData(days.toList(),costs.toList(),names)
    }
}
