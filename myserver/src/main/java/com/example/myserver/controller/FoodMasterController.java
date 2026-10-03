package com.example.myserver.controller;

import com.example.myserver.dto.food.FoodMasterSearchResponse;
import com.example.myserver.service.FoodMasterService;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/foods")
public class FoodMasterController {
    private final FoodMasterService foods;

    public FoodMasterController(FoodMasterService foods) {
        this.foods = foods;
    }

    @GetMapping("/search")
    public List<FoodMasterSearchResponse> search(@RequestParam String keyword) {
        return foods.search(keyword);
    }

    @GetMapping("/{id}")
    public FoodMasterSearchResponse get(@PathVariable Long id) {
        return foods.get(id);
    }
}
