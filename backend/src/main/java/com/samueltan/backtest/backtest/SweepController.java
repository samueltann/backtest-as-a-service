package com.samueltan.backtest.backtest;

import com.samueltan.backtest.backtest.dto.SweepDtos.SweepDetail;
import com.samueltan.backtest.backtest.dto.SweepRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/sweeps")
public class SweepController {

    private final SweepService service;

    public SweepController(SweepService service) {
        this.service = service;
    }

    /** Accept the sweep, return the job, let the client poll. */
    @PostMapping
    public ResponseEntity<SweepDetail> submit(@Valid @RequestBody SweepRequest request,
                                              Authentication auth) {
        SweepDetail sweep = service.submit(request, userId(auth));
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(sweep);
    }

    @GetMapping("/{id}")
    public SweepDetail get(@PathVariable UUID id, Authentication auth) {
        return service.get(id, userId(auth));
    }

    private Long userId(Authentication auth) {
        return (Long) auth.getPrincipal();
    }
}
