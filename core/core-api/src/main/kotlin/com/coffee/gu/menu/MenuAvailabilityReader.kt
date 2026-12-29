package com.coffee.gu.menu

import com.coffee.gu.config.CacheConfig
import org.springframework.cache.annotation.Cacheable
import org.springframework.stereotype.Component

@Component
class MenuAvailabilityReader(
    private val menuRecipeRepository: MenuRecipeRepository,
    private val ingredientRepository: IngredientRepository,
) {
    @Cacheable(cacheNames = [CacheConfig.STORE_SOLD_OUT_MENUS_CACHE], key = "#storeId", sync = true)
    fun findSoldOutMenus(storeId: Long): StoreSoldOutMenus {
        val recipes = menuRecipeRepository.findAll()
        if (recipes.isEmpty()) return StoreSoldOutMenus.EMPTY

        val ingredients = ingredientRepository.findAllByStoreId(storeId)
            .associateBy { it.ingredientId }

        val soldOutMenuIds = mutableSetOf<Long>()
        val recipesByMenuId = recipes.groupBy { it.menuId }

        for ((menuId, menuRecipes) in recipesByMenuId) {
            val isSoldOut = menuRecipes.any { recipe ->
                val ingredient = ingredients[recipe.ingredientId]
                ingredient == null || !ingredient.isAvailable
            }
            if (isSoldOut) {
                soldOutMenuIds.add(menuId)
            }
        }

        return StoreSoldOutMenus(soldOutMenuIds)
    }
}
