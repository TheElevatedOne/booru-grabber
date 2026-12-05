# bash completion for booru-grabber

_booru_grabber()
{
    local cur prev
    _init_completion || return

    case $prev in
        --profile | --import-profile)
            _filedir -d
            return
            ;;
    esac
    if [[ $cur == -* ]]; then
        COMPREPLY=($(compgen -W '-h --help --help-all --help-gtk --profile --portable --import-profile --minimize
            -d --debug -v --version' -- "$cur"))
    fi
} &&
    complete -F _booru_grabber booru-grabber
