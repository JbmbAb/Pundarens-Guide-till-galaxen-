// Verkstadsprov (etapp 5, ruttritning): läser appens egna och hopfogade rutter (EgenRutt.kt) med
// Ferrostars egen OSRM-parser och kör dem genom Ferrostars navigeringskärna med en simulerad position
// längs linjen och samma inställningar som appen (OfflineNavigator.navigationConfig).
//
// cargo run --release -- ../../../truth/core/build/ritning-osrm/*.json
use ferrostar::deviation_detection::{RouteDeviation, RouteDeviationTracking};

use ferrostar::navigation_controller::models::{CourseFiltering, NavigationControllerConfig, TripState, WaypointAdvanceMode};
use ferrostar::navigation_controller::step_advance::{step_advance_distance_entry_and_exit, step_advance_distance_to_end_of_step};
use ferrostar::navigation_controller::create_navigator;
use ferrostar::routing_adapters::osrm::OsrmResponseParser;
use ferrostar::routing_adapters::RouteResponseParser;
use ferrostar::simulation::{advance_location_simulation, location_simulation_from_route, LocationBias};

fn main() {
    for path in std::env::args().skip(1) {
        let route = OsrmResponseParser::new(6).parse_response(std::fs::read(&path).unwrap()).unwrap().remove(0);
        let config = NavigationControllerConfig {
            waypoint_advance: WaypointAdvanceMode::WaypointWithinRange(100.0),
            step_advance_condition: step_advance_distance_entry_and_exit(30, 5, 32),
            arrival_step_advance_condition: step_advance_distance_to_end_of_step(10, 32),
            route_deviation_tracking: RouteDeviationTracking::StaticThreshold { minimum_horizontal_accuracy: 15, max_acceptable_deviation: 50.0 },
            snapped_location_course_filtering: CourseFiltering::SnapToRoute,
        };
        let nav = create_navigator(route.clone(), config, false);
        let mut sim = location_simulation_from_route(&route, Some(5.0), LocationBias::None).unwrap();
        let mut state = nav.get_initial_state(sim.current_location.clone());
        let mut spoken = Vec::new();
        if let TripState::Navigating { spoken_instruction: Some(s), .. } = state.trip_state() { spoken.push(s.text.clone()); }
        let mut deviations = 0;
        let mut last_steps = usize::MAX;
        let mut done = false;
        for _ in 0..20000 {
            let next = advance_location_simulation(&sim);
            let moved = next.current_location.coordinates != sim.current_location.coordinates;
            sim = next;
            state = nav.update_user_location(sim.current_location.clone(), state);
            match state.trip_state() {
                TripState::Navigating { remaining_steps, spoken_instruction, deviation, .. } => {
                    if remaining_steps.len() != last_steps { last_steps = remaining_steps.len(); }
                    if let Some(s) = spoken_instruction { if spoken.last() != Some(&s.text) { spoken.push(s.text.clone()); } }
                    if let RouteDeviation::Deviation { .. } = deviation { deviations += 1; }
                }
                TripState::Complete { .. } => { done = true; break; }
                _ => {}
            }
            if !moved { break; }
        }
        let remaining = if let TripState::Navigating { remaining_steps, .. } = state.trip_state() { remaining_steps.len() } else { 0 };
        println!("{path}: {} | {} steg kvar | avvikelser: {deviations} | {} talbesked", if done { "FRAMME (Complete)" } else { "INTE framme" }, remaining, spoken.len());
        for s in &spoken { println!("   » {s}"); }
    }
}
