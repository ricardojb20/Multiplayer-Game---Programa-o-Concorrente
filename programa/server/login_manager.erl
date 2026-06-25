-module(login_manager).
-export([start_login_manager/0]).

start_login_manager() ->
    Pid = spawn(fun() -> login_loop(#{}) end),
    register(login_manager, Pid),
    io:format("Login manager started.~n").

login_loop(Map) ->
    receive
        {Request, From} ->
            {Res, NewMap} = handle_auth(Request, Map),
            From ! {login_manager, Res},
            login_loop(NewMap)
    end.

handle_auth({create_account, Username, Passwd}, Map) ->
    case maps:find(Username, Map) of
        error ->
            {ok, maps:put(Username, {Passwd, false}, Map)};
        {ok, _} ->
            {user_exists, Map}
    end;

handle_auth({login, Username, Passwd}, Map) ->
    case maps:find(Username, Map) of
        {ok, {Passwd, false}} ->
            {ok, maps:put(Username, {Passwd, true}, Map)};
        {ok, {Passwd, true}} ->
            {already_logged_in, Map};
        {ok, {_, _}} ->
            {invalid_password, Map};
        error ->
            {user_not_found, Map}
    end;

handle_auth({logout, Username}, Map) ->
    case maps:find(Username, Map) of
        {ok, {Passwd, true}} ->
            {ok, maps:put(Username, {Passwd, false}, Map)};
        {ok, {_, false}} ->
            {not_logged_in, Map};
        error ->
            {user_not_found, Map}
    end.