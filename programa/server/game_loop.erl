-module(game_loop).
-export([start/2]).

-define(WIDTH,  800).
-define(HEIGHT, 600).
-define(TICK_MS, 50).          
-define(GAME_DURATION, 120000). 
-define(FRICTION, 0.90).
-define(MIN_MASS, 200.0).       
-define(INITIAL_MASS, 1250.0).  
-define(TORQUE, 1875.0).
-define(FORCE,  12500.0).
-define(NUM_EDIBLE,  10).
-define(NUM_POISON,  5).

start(Players, ManagerPid) ->
    State = init_state(Players),
    wait_for_start(State, ManagerPid, []).

wait_for_start(State, ManagerPid, Waiting) ->
    receive
        {wait_start, From} ->
            From ! {game_manager, game_created_waiting},
            wait_for_start(State, ManagerPid, [From | Waiting]);

        start ->
            Players = maps:get(players, State),
            N = length(Players),
            [From ! {game_manager, game_start, N, Players} || From <- Waiting],
            timer:send_after(?GAME_DURATION, self(), game_time_up),
            tick_loop(State, ManagerPid);

        {leave, _} ->
            wait_for_start(State, ManagerPid, Waiting)
    end.

init_state(Players) ->
    PlayerStates = [init_player(Username, Pid) || {Username, Pid} <- Players],
    Objects = init_objects(),
    #{players => PlayerStates, objects => Objects}.

init_player(Username, Pid) ->
    #{
        username => Username,
        pid      => Pid,
        x        => float(rand:uniform(?WIDTH)),
        y        => float(rand:uniform(?HEIGHT)),
        vx       => 0.0,
        vy       => 0.0,
        angle    => rand:uniform() * 2 * math:pi(),
        mass     => ?INITIAL_MASS,
        score    => 0,
        keys     => #{left => false, right => false, forward => false}
    }.

init_objects() ->
    Edible = lists:foldl(fun(I, Acc) ->
        [make_object_no_overlap(edible, I, Acc) | Acc]
    end, [], lists:seq(1, ?NUM_EDIBLE)),
    All = lists:foldl(fun(I, Acc) ->
        [make_object_no_overlap(poison, ?NUM_EDIBLE + I, Acc) | Acc]
    end, Edible, lists:seq(1, ?NUM_POISON)),
    All.

make_object(Type, Id) ->
    Radius = case Type of
        edible -> 5.0 + rand:uniform() * 20.0;  %% 5–30 px, spans initial player radius (~20)
        poison -> 3.0 + rand:uniform() * 10.0    %% 3–10 px
    end,
    #{
        id     => Id,
        type   => Type,
        x      => Radius + (rand:uniform() * (?WIDTH - 2 * Radius)),
        y      => Radius + (rand:uniform() * (?HEIGHT - 2 * Radius)),
        radius => Radius
    }.

make_object_no_overlap(Type, Id, Existing) ->
    make_object_no_overlap(Type, Id, Existing, 20).

make_object_no_overlap(Type, Id, _Existing, 0) ->
    make_object(Type, Id);
make_object_no_overlap(Type, Id, Existing, Tries) ->
    Obj = make_object(Type, Id),
    Overlaps = lists:any(fun(Other) ->
        Dist = distance(maps:get(x, Obj),   maps:get(y, Obj),
                        maps:get(x, Other), maps:get(y, Other)),
        Dist < maps:get(radius, Obj) + maps:get(radius, Other)
    end, Existing),
    case Overlaps of
        false -> Obj;
        true  -> make_object_no_overlap(Type, Id, Existing, Tries - 1)
    end.

tick_loop(State, ManagerPid) ->
    erlang:send_after(?TICK_MS, self(), tick),
    tick_loop_wait(State, ManagerPid).

tick_loop_wait(State, ManagerPid) ->
    receive
        tick ->
            NewState = tick(State),
            broadcast_state(NewState),
            tick_loop(NewState, ManagerPid);

        game_time_up ->
            end_game(State, ManagerPid);

        {wait_start, From} ->
            Players = maps:get(players, State),
            From ! {game_manager, game_start, length(Players), Players},
            tick_loop_wait(State, ManagerPid);

        {input, Username, Key, Action} ->
            NewState = handle_input(State, Username, Key, Action),
            tick_loop_wait(NewState, ManagerPid);

        {leave, Username} ->
            Players = maps:get(players, State),
            NewPlayers = lists:filter(fun(P) -> maps:get(username, P) =/= Username end, Players),
            case NewPlayers of
                [] ->
                    ManagerPid ! {game_finished, []};
                _ ->
                    Remaining = [maps:get(pid, P) || P <- NewPlayers],
                    [Pid ! {game_manager, game_over} || Pid <- Remaining],
                    ManagerPid ! {game_finished, []}
            end;

        game_over ->
            Players = maps:get(players, State),
            [maps:get(pid, P) ! {game_manager, game_over} || P <- Players],
            ManagerPid ! {game_finished, []}
    end.

tick(State) ->
    Players = maps:get(players, State),
    Objects = maps:get(objects, State),
    Players1 = [apply_forces(P) || P <- Players],
    Players2 = [move_player(P) || P <- Players1],
    {Players3, Objects1} = handle_object_collisions(Players2, Objects),
    {Players4, Objects2} = handle_player_collisions(Players3, Objects1),
    Objects3 = ensure_min_edible(Players4, Objects2),
    State#{players := Players4, objects := Objects3}.

apply_forces(Player) ->
    Keys  = maps:get(keys, Player),
    Mass  = maps:get(mass, Player),
    Angle = maps:get(angle, Player),
    Vx    = maps:get(vx, Player),
    Vy    = maps:get(vy, Player),

    AngularAcc = ?TORQUE / Mass,
    NewAngle = case {maps:get(left, Keys), maps:get(right, Keys)} of
        {true, false} -> Angle - AngularAcc * (?TICK_MS / 1000.0);
        {false, true} -> Angle + AngularAcc * (?TICK_MS / 1000.0);
        _             -> Angle
    end,

    LinearAcc = ?FORCE / Mass,
    {NewVx, NewVy} = case maps:get(forward, Keys) of
        true ->
            Dt = ?TICK_MS / 1000.0,
            {Vx + math:cos(NewAngle) * LinearAcc * Dt,
             Vy + math:sin(NewAngle) * LinearAcc * Dt};
        false ->
            {Vx, Vy}
    end,

    Player#{
        angle := NewAngle,
        vx    := NewVx * ?FRICTION,
        vy    := NewVy * ?FRICTION
    }.

move_player(Player) ->
    X  = maps:get(x, Player),
    Y  = maps:get(y, Player),
    Vx = maps:get(vx, Player),
    Vy = maps:get(vy, Player),
    Mass = maps:get(mass, Player),
    Radius = radius(Mass),

    NewX = X + Vx,
    NewY = Y + Vy,

    {ClampedX, NewVx} = clamp(NewX, Radius, ?WIDTH - Radius, Vx),
    {ClampedY, NewVy} = clamp(NewY, Radius, ?HEIGHT - Radius, Vy),

    Player#{x := ClampedX, y := ClampedY, vx := NewVx, vy := NewVy}.
clamp(Val, Min, _Max, _V) when Val < Min -> {Min, 0.0};
clamp(Val, _Min, Max, _V) when Val > Max -> {Max, 0.0};
clamp(Val, _Min, _Max, V) -> {Val, V}.

handle_object_collisions(Players, Objects) ->
    lists:foldl(fun(Player, {Ps, Objs}) ->
        {NewPlayer, NewObjs} = check_player_objects(Player, Objs),
        NewPs = lists:map(fun(P) ->
            case maps:get(username, P) =:= maps:get(username, NewPlayer) of
                true  -> NewPlayer;
                false -> P
            end
        end, Ps),
        {NewPs, NewObjs}
    end, {Players, Objects}, Players).

check_player_objects(Player, Objects) ->
    lists:foldl(fun(Obj, {P, Objs}) ->
        case object_collision(P, Obj) of
            none    -> {P, [Obj | Objs]};
            poison  ->
                ObjMass = maps:get(radius, Obj) * maps:get(radius, Obj) * math:pi(),
                Mass = max(?MIN_MASS, maps:get(mass, P) - ObjMass),
                NewObj = make_object_no_overlap(poison, maps:get(id, Obj), Objs),  %% respawn
                {P#{mass := Mass}, [NewObj | Objs]};
            capture ->
                Mass = maps:get(mass, P) + maps:get(radius, Obj) * maps:get(radius, Obj) * math:pi(),
                NewObj = make_object_no_overlap(edible, maps:get(id, Obj), Objs),  %% respawn sem overlap
                {P#{mass := Mass}, [NewObj | Objs]}
        end
    end, {Player, []}, Objects).

object_collision(Player, Obj) ->
    Px = maps:get(x, Player), Py = maps:get(y, Player),
    Ox = maps:get(x, Obj),    Oy = maps:get(y, Obj),
    Pr = radius(maps:get(mass, Player)),
    Or = maps:get(radius, Obj),
    Dist = distance(Px, Py, Ox, Oy),
    Type = maps:get(type, Obj),
    if
        Type =:= poison, Dist < Pr + Or -> poison;       
        Type =:= edible, Dist + Or < Pr -> capture;    
        true -> none
    end.

handle_player_collisions(Players, Objects) ->
    handle_player_collisions(Players, Players, Objects).

handle_player_collisions([], _All, Objects) -> {[], Objects};

handle_player_collisions([P | Rest], All, Objects) ->
    {NewP, NewRest, NewObjects} = check_against_others(P, Rest, All, Objects),
    {RestResult, FinalObjects} = handle_player_collisions(NewRest, All, NewObjects),
    {[NewP | RestResult], FinalObjects}.

check_against_others(Player, Others, _All, Objects) ->
    lists:foldl(fun(Other, {P, Os, Objs}) ->
        case player_capture(P, Other) of
            {captures, NewP, NewOther} ->
                NewOs = lists:map(fun(O) ->
                    case maps:get(username, O) =:= maps:get(username, NewOther) of
                        true  -> NewOther;
                        false -> O
                    end
                end, Os),
                {NewP, NewOs, Objs};
            none ->
                case player_capture(Other, P) of
                    {captures, NewOther, NewP} ->
                        NewOs = lists:map(fun(O) ->
                            case maps:get(username, O) =:= maps:get(username, NewOther) of
                                true  -> NewOther;
                                false -> O
                            end
                        end, Os),
                        {NewP, NewOs, Objs};
                    none ->
                        {P, Os, Objs}
                end
        end
    end, {Player, Others, Objects}, Others).

player_capture(P1, P2) ->
    X1 = maps:get(x, P1), Y1 = maps:get(y, P1), R1 = radius(maps:get(mass, P1)),
    X2 = maps:get(x, P2), Y2 = maps:get(y, P2), R2 = radius(maps:get(mass, P2)),
    Dist = distance(X1, Y1, X2, Y2),
    if
        R1 > R2, Dist + R2 < R1 ->
            %% P2's centre is inside P1 — P1 captures P2
            GainMass = maps:get(mass, P2) / 4.0,
            NewP1 = P1#{
                mass  := maps:get(mass, P1) + GainMass,
                score := maps:get(score, P1) + 1
            },
            NewP2 = P2#{
                mass := max(?MIN_MASS, maps:get(mass, P2) - GainMass),
                x    := float(rand:uniform(?WIDTH)),
                y    := float(rand:uniform(?HEIGHT))
            },
            {captures, NewP1, NewP2};
        true -> none
    end.

ensure_min_edible(Players, Objects) ->
    MinPlayerRadius = lists:min([radius(maps:get(mass, P)) || P <- Players]),
    HasSmaller = lists:any(fun(O) ->
        maps:get(type, O) =:= edible andalso maps:get(radius, O) < MinPlayerRadius
    end, Objects),
    case HasSmaller of
        true  -> Objects;
        false ->
            NewObj = (make_object(edible, erlang:unique_integer([positive])))#{
                radius => MinPlayerRadius * 0.5
            },
            [NewObj | Objects]
    end.

handle_input(State, Username, Key, Action) ->
    Players = maps:get(players, State),
    NewPlayers =
        lists:map(fun(P) ->
            case maps:get(username, P) of
                Username ->
                    Keys = maps:get(keys, P),
                    NewKeys =
                        case Action of
                            press ->
                                Keys#{Key => true};
                            release ->
                                Keys#{Key => false}
                        end,
                    P#{keys := NewKeys};
                _ ->
                    P
            end
        end, Players),
    State#{players := NewPlayers}.

broadcast_state(State) ->
    Players = maps:get(players, State),
    Objects = maps:get(objects, State),
    Msg = encode_state(Players, Objects),
    [maps:get(pid, P) ! {game_state, Msg} || P <- Players].

encode_state(Players, Objects) ->
    PlayerStr = string:join(
        [io_lib:format("P:~s:~.1f:~.1f:~.1f:~.1f:~.1f:~.1f:~p",
            [maps:get(username, P),
             maps:get(x, P), maps:get(y, P),
             maps:get(vx, P), maps:get(vy, P),
             maps:get(angle, P),
             maps:get(mass, P),
             maps:get(score, P)])
        || P <- Players], ";"),
    ObjectStr = string:join(
        [io_lib:format("O:~p:~s:~.1f:~.1f:~.1f",
            [maps:get(id, O),
             atom_to_list(maps:get(type, O)),
             maps:get(x, O), maps:get(y, O),
             maps:get(radius, O)])
        || O <- Objects], ";"),
    PlayerStr ++ "|" ++ ObjectStr.

end_game(State, ManagerPid) ->
    Players = maps:get(players, State),
    Scores = [{maps:get(username, P), maps:get(score, P)} || P <- Players],
    MaxScore = lists:max([S || {_, S} <- Scores]),
    Winners = [U || {U, S} <- Scores, S =:= MaxScore],
    SortedScores = lists:sort(fun({_, S1}, {_, S2}) -> S1 >= S2 end, Scores),
    [maps:get(pid, P) ! {game_manager, game_over, SortedScores} || P <- Players],
    case Winners of
        [Winner] ->
            ManagerPid ! {game_finished, [{Winner, MaxScore}]};
        _ ->
            ManagerPid ! {game_finished, []}
    end.

radius(Mass) -> math:sqrt(Mass / math:pi()).

distance(X1, Y1, X2, Y2) ->
    math:sqrt((X2-X1)*(X2-X1) + (Y2-Y1)*(Y2-Y1)).