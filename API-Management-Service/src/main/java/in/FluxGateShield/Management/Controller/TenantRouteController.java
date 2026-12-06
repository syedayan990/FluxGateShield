package in.FluxGateShield.Management.Controller;

import in.FluxGateShield.Management.DTOs.RequestDto.RouteRequest;
import in.FluxGateShield.Management.DTOs.RequestDto.RouteStatusRequest;
import in.FluxGateShield.Management.DTOs.ResponseDto.AuditRecordResponse;
import in.FluxGateShield.Management.DTOs.ResponseDto.RouteResponse;
import in.FluxGateShield.Management.DTOs.ResponseDto.RouteVersionResponse;
import in.FluxGateShield.Management.Service.RouteService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/tenant")
public class TenantRouteController {

    private RouteService routeService;

    public TenantRouteController(RouteService routeService) {
        this.routeService = routeService;
    }

    /// CRUD for routes
    // 1-create
    @PostMapping("/route")
    public ResponseEntity<RouteResponse> create(
            @Valid @RequestBody RouteRequest routeRequest
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(routeService.create(routeRequest));
    }

    //2- get
    @GetMapping("/route/{id}")
    public ResponseEntity<RouteResponse> findById(
            @PathVariable Long id
    ) {
        return ResponseEntity.status(HttpStatus.OK)
                .body(routeService.findById(id));
    }

    //3- getAll
    @GetMapping("/route")
    public ResponseEntity<List<RouteResponse>> findAll() {
        return ResponseEntity.status(HttpStatus.OK)
                .body(routeService.findAllForTenant());
    }

    //4- update
    @PutMapping("/route/{id}")
    public ResponseEntity<RouteResponse> update(
            @PathVariable Long id,
            @Valid @RequestBody RouteRequest routeRequest) {
        return ResponseEntity.status(HttpStatus.OK)
                .body(routeService.update(id, routeRequest));
    }

    //5- change status
    @PatchMapping("/route/{id}")
    public ResponseEntity<RouteResponse> changeStatus(
            @PathVariable Long id,   // BUG FIX: without @PathVariable, id was always null
            @Valid @RequestBody RouteStatusRequest routeStatusRequest) {
        return ResponseEntity.status(HttpStatus.OK)
                .body(routeService.changeStatus(id, routeStatusRequest));
    }

    //6- delete
    @DeleteMapping("/route/{id}")
    public ResponseEntity<RouteResponse> delete(@PathVariable Long id) {
        routeService.delete(id);
        return ResponseEntity.status(HttpStatus.NO_CONTENT)
                .build();
    }

    // / for store version as a snapshot
    @GetMapping("/route-versions/{routeId}")
    public ResponseEntity<List<RouteVersionResponse>> getVersion(
            @PathVariable String routeId
    ) {
        return ResponseEntity.status(HttpStatus.OK)
                .body(routeService.getVersion(routeId));
    }

    @GetMapping("/audit-records")
    public ResponseEntity<List<AuditRecordResponse>> getAuditRecord(){
        return ResponseEntity.status(HttpStatus.OK).body(routeService.getAuditRecords());
    }

}
