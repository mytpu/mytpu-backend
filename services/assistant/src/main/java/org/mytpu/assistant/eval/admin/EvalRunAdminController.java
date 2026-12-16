package org.mytpu.assistant.eval.admin;

import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Внутренний API прогонов замера ассистента; проксируется шлюзом и закрыт тем же ключом, что и вопросы. */
@RestController
@RequestMapping("/admin/eval/runs")
public class EvalRunAdminController {
    private final EvalRunManager runs;

    public EvalRunAdminController(EvalRunManager runs) {
        this.runs = runs;
    }

    @PostMapping
    public ResponseEntity<EvalRunStore.RunSummary> start() {
        return ResponseEntity.accepted().body(runs.start());
    }

    @GetMapping
    public List<EvalRunStore.RunSummary> list(@RequestParam(defaultValue = "20") int limit) {
        return runs.list(limit);
    }

    @GetMapping("/{id}")
    public EvalRunStore.RunDetail detail(@PathVariable long id) {
        return runs.detail(id);
    }
}
